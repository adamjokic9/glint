import SwiftUI

enum AppSection: String, CaseIterable, Identifiable {
    // Sports first (Adam's choice): the quickest thing to reach when the app opens.
    case sports = "Sports", home = "Home", live = "Live TV Guide", movies = "Movies", series = "Series", history = "History", settings = "Settings"
    var id: String { rawValue }
    var icon: String {
        switch self {
        case .home: return "house"
        case .live: return "dot.radiowaves.left.and.right"
        case .movies: return "film"
        case .series: return "play.square.stack"
        case .sports: return "sportscourt"
        case .history: return "clock.arrow.circlepath"
        case .settings: return "gearshape"
        }
    }
}

struct MainView: View {
    let api: XtreamAPI
    @StateObject private var library = Library()
    @StateObject private var playback = Playback()
    @EnvironmentObject var session: Session
    @EnvironmentObject var settings: AppSettings
    @StateObject private var live: LiveStore
    @StateObject private var movies: VODStore<Movie>
    @StateObject private var series: VODStore<Series>
    @StateObject private var sports = SportsStore()
    @StateObject private var egg = EasterEgg()
    @State private var section: AppSection = {
        switch AppSettings.shared.startupScreen {
        case "movies": return .movies
        case "series": return .series
        case "sports": return .sports
        case "history": return .history
        case "home": return .home
        default: return .live
        }
    }()

    @State private var liveStartedFullScreen = false
    /// Full screen (or Multiview) was opened from Sports: leaving it goes back to Sports.
    @State private var returnToSports = false

    init(api: XtreamAPI) {
        self.api = api
        _live = StateObject(wrappedValue: LiveStore(api: api))
        _movies = StateObject(wrappedValue: VODStore(kind: "vod", api: api) {
            async let c = api.vodCategories()
            async let m = api.vodStreams()
            return try await (c, m)
        })
        _series = StateObject(wrappedValue: VODStore(kind: "series", api: api) {
            async let c = api.seriesCategories()
            async let s = api.series()
            return try await (c, s)
        })
    }

    var body: some View {
        let showRail = !(live.fullScreen && section == .live)
        ZStack(alignment: .leading) {
            content
            // New colours redraw everything (Settings keeps its own state while you pick them).
            .id(section == .settings ? Palette.standard : settings.palette)
            // minWidth/minHeight 0: a section that asks for more room than the window has must
            // not widen the window's layout (it would push the side menu off screen).
            .frame(minWidth: 0, maxWidth: .infinity, minHeight: 0, maxHeight: .infinity)
            .padding(.leading, showRail ? (railOpen ? Self.railWide : Self.railSlim) : 0)
            .ignoresSafeArea(.all, edges: live.fullScreen ? .all : [])
            if showRail {
                rail.id(settings.palette)
            }
        }
        .background(GlowBackground().id(settings.palette))
        .overlay {
            if let r = playback.request {
                // One player for episode after episode: full screen stays as it is, and the old stream closes
                // before the next one opens (many accounts allow one connection).
                VODPlayer(api: api, request: r, onNext: { playback.request = $0 }) { playback.request = nil }
                    .transition(.opacity)
            }
        }
        .environmentObject(library)
        .environmentObject(playback)
        .task { await live.load() }
        // Movies and Series Trending rows, filled in the background a few seconds after start (Live loads first).
        .task {
            try? await Task.sleep(for: .seconds(4))
            await movies.prefetchTrending(update: live.playlistUpdate)
            await series.prefetchTrending(update: live.playlistUpdate)
        }
        // Scores for alerts in any tab (and for Sports itself).
        .task { await sports.run() }
        .overlay(alignment: .top) {
            if let a = sports.alert {
                SportsAlertBanner(alert: a, onWatch: {
                    sports.alert = nil
                    sports.pendingWatch = a.game
                    section = .sports
                }, onDismiss: { if sports.alert?.id == a.id { sports.alert = nil } })
                .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .animation(.snappy(duration: 0.3), value: sports.alert)
        .overlay(alignment: .bottom) {
            if let n = live.notice {
                Text(n).font(.system(size: 13, weight: .semibold)).foregroundStyle(.white)
                    .padding(.horizontal, 16).padding(.vertical, 10)
                    .background(.black.opacity(0.8), in: RoundedRectangle(cornerRadius: 12))
                    .padding(.bottom, 40)
                    .task(id: n) { try? await Task.sleep(for: .seconds(5)); if live.notice == n { live.notice = nil } }
            }
        }
        .overlay { EasterEggPopup(egg: egg) }
        .animation(.easeOut(duration: 0.2), value: egg.showing)
        .onAppear { egg.start() }
        .task {
            // Automatic playlist and TV Guide updates while the app is open. Checked every minute
            // against the last update time, so they also catch up after the Mac wakes from sleep.
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(60))
                if Task.isCancelled { break }
                if Self.due(settings.playlistRefreshMinutes, since: settings.lastPlaylistUpdate) {
                    await live.updatePlaylist()
                }
                if Self.due(settings.epgRefreshMinutes, since: settings.lastEPGUpdate) {
                    await live.refreshEPG()
                }
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: .openSettings)) { _ in section = .settings }
        .onChange(of: live.fullScreen) { _, on in
            // Live full screen: the video fills the screen and the window goes macOS full screen.
            if on {
                liveStartedFullScreen = AppWindow.isFullScreen
                if section != .live { section = .live }
                AppWindow.setFullScreen(true)
            } else {
                if !liveStartedFullScreen { AppWindow.setFullScreen(false) }
                if returnToSports { returnToSports = false; section = .sports }
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: NSWindow.didExitFullScreenNotification)) { _ in
            // Leaving full screen with the green button or Esc also brings back the normal layout.
            if live.fullScreen { liveStartedFullScreen = true; live.fullScreen = false }
        }
        .onChange(of: section) { _, s in
            if s != .live && live.fullScreen { live.fullScreen = false }
            if s != .live && s != .sports { returnToSports = false }
        }
        // Recent channels: every live channel played (guide, full screen, Sports, Home, Multiview).
        .onChange(of: live.current?.id) { _, _ in
            guard let ch = live.current else { return }
            library.record(HistoryItem(kind: .live, streamId: ch.id, ext: "ts", title: ch.name,
                                       subtitle: "Live TV", image: ch.logo))
        }
        .onReceive(session.$account) { acc in live.maxConnections = Int(acc?.maxConnections ?? "") ?? 1 }
    }

    static func due(_ minutes: Int, since last: Date?) -> Bool {
        guard minutes > 0 else { return false }
        guard let last else { return true }
        return Date().timeIntervalSince(last) >= Double(minutes) * 60
    }

    @ViewBuilder private var content: some View {
        switch section {
        case .home:
            HomeView(api: api, live: live) { item in
                if let ch = live.channel(item.streamId) {
                    live.play(ch); section = .live
                }
            } onOpen: { section = $0 }
        case .live: LiveGuideView(store: live)
        case .movies: MoviesView(api: api, store: movies, playlistUpdate: live.playlistUpdate)
        case .series: SeriesView(api: api, store: series, playlistUpdate: live.playlistUpdate)
        case .sports:
            SportsView(store: sports, live: live, onPlay: { ch, backups in
                // Watch: straight to the game, full screen (next channel if it doesn't start).
                // Switch to Live TV first, then go full screen once its player is on screen.
                section = .live
                returnToSports = true
                live.playGame(ch, backups: backups)
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { live.fullScreen = true }
            }, onFind: { network in
                // Nothing certain: show the channels whose names match the game's TV network.
                live.selectedCategory = LiveStore.allId
                live.search = network
                section = .live
            }) { chans in
                // Multiview from Sports: the Live TV Guide opens these together.
                returnToSports = true
                live.pendingMulti = chans
                section = .live
            }
        case .history:
            HistoryView(api: api) { item in
                if let ch = live.channel(item.streamId) {
                    live.play(ch); section = .live
                }
            }
        case .settings: SettingsView(api: api, live: live).environmentObject(sports)
        }
    }

    static let railSlim: CGFloat = 58
    static let railWide: CGFloat = 200
    @State private var railOpen = false

    /// Low-profile menu down the left: icons only, opening (with labels, ping and clock) while the
    /// pointer is on it, and retracting as soon as you pick a section or move away. The content moves
    /// over to make room instead of being covered (Adam's ask).
    private var rail: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 10) {
                Image(nsImage: NSApp.applicationIconImage).resizable().frame(width: 30, height: 30)
                if railOpen { Text("ATV").font(.system(size: 15, weight: .heavy)).tracking(4).fixedSize() }
            }
            .padding(.leading, 4).padding(.top, 14).padding(.bottom, 16)
            ForEach(AppSection.allCases) { s in
                let on = section == s
                Button {
                    withAnimation(.snappy(duration: 0.2)) { section = s; railOpen = false }
                } label: {
                    HStack(spacing: 12) {
                        Image(systemName: s.icon)
                            .font(.system(size: 15, weight: on ? .semibold : .regular))
                            .frame(width: 22)
                        if railOpen {
                            Text(s.rawValue).font(.system(size: 13, weight: on ? .bold : .medium))
                                .lineLimit(1).fixedSize()
                        }
                        Spacer(minLength: 0)
                    }
                    .foregroundStyle(on ? Theme.text : Theme.textDim)
                    .padding(.horizontal, 9).frame(height: 36)
                    .background {
                        if on {
                            RoundedRectangle(cornerRadius: 10).fill(Theme.surfaceHigh)
                                .overlay(alignment: .leading) {
                                    Capsule().fill(Theme.gradient).frame(width: 3, height: 16).offset(x: -1)
                                }
                        }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .help(s.rawValue)
                .keyboardShortcut(KeyEquivalent(Character(String(AppSection.allCases.firstIndex(of: s)! + 1))), modifiers: .command)
            }
            Spacer(minLength: 0)
            VStack(alignment: .leading, spacing: 8) {
                if let ms = live.serverPing {
                    if railOpen { PingPill(ms: ms) } else {
                        Circle().fill(PingBadge.color(ms)).frame(width: 7, height: 7).padding(.leading, 16)
                            .help(ms < 0 ? "Server offline" : "Server \(Int(ms)) ms")
                    }
                }
                TimelineView(.everyMinute) { ctx in
                    Text(Fmt.time(ctx.date))
                        .font(.system(size: railOpen ? 15 : 10, weight: .bold).monospacedDigit())
                        .foregroundStyle(railOpen ? Theme.text : Theme.textDim)
                        .lineLimit(1).fixedSize()
                }
                .padding(.leading, railOpen ? 4 : 0)
            }
            .padding(.bottom, 14)
        }
        .padding(.horizontal, 8)
        .frame(width: railOpen ? Self.railWide : Self.railSlim, alignment: .leading)
        .frame(maxHeight: .infinity)
        .background {
            if railOpen {
                Rectangle().fill(Theme.background.opacity(0.97))
                    .shadow(color: .black.opacity(0.35), radius: 18, x: 6)
            } else {
                LinearGradient(colors: [Theme.background.opacity(0.6), .clear], startPoint: .leading, endPoint: .trailing)
            }
        }
        .clipped()
        .contentShape(Rectangle())
        .onHover { h in withAnimation(.snappy(duration: 0.18)) { railOpen = h } }
    }
}

/// "● 38 ms" server or channel response time.
struct PingPill: View {
    let ms: Double
    var body: some View {
        HStack(spacing: 5) {
            Circle().fill(PingBadge.color(ms))
                .frame(width: 6, height: 6)
            Text(ms < 0 ? "offline" : "\(Int(ms)) ms").font(.system(size: 11, weight: .semibold).monospacedDigit())
        }
        .foregroundStyle(Theme.text.opacity(0.75))
        .padding(.horizontal, 8).padding(.vertical, 4)
        .background(Theme.surfaceHigh, in: Capsule())
    }
}
