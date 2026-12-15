import SwiftUI

enum AppSection: String, CaseIterable, Identifiable {
    case home = "Home", live = "Live TV Guide", movies = "Movies", series = "Series", sports = "Sports", history = "History", settings = "Settings"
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
    @StateObject private var sports = SportsStore()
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

    init(api: XtreamAPI) {
        self.api = api
        _live = StateObject(wrappedValue: LiveStore(api: api))
    }

    var body: some View {
        VStack(spacing: 0) {
            if !(live.fullScreen && section == .live) {
                topBar.id(settings.palette)
            }
            content
            // New colours redraw everything (Settings keeps its own state while you pick them).
            .id(section == .settings ? Palette.standard : settings.palette)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .ignoresSafeArea(.all, edges: live.fullScreen ? .all : [])
        }
        .background(GlowBackground().id(settings.palette))
        .overlay {
            if let r = playback.request {
                VODPlayer(url: r.url, title: r.title, resumeKey: r.key) { playback.request = nil }
                    .onAppear { library.record(r.item) }
                    .id(r.id)
                    .transition(.opacity)
            }
        }
        .environmentObject(library)
        .environmentObject(playback)
        .task { await live.load() }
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
            } else if !liveStartedFullScreen {
                AppWindow.setFullScreen(false)
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: NSWindow.didExitFullScreenNotification)) { _ in
            // Leaving full screen with the green button or Esc also brings back the normal layout.
            if live.fullScreen { liveStartedFullScreen = true; live.fullScreen = false }
        }
        .onChange(of: section) { _, s in if s != .live && live.fullScreen { live.fullScreen = false } }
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
                if let ch = live.channels.first(where: { $0.id == item.streamId }) {
                    live.play(ch); section = .live
                }
            } onOpen: { section = $0 }
        case .live: LiveGuideView(store: live)
        case .movies: MoviesView(api: api)
        case .series: SeriesView(api: api)
        case .sports:
            SportsView(store: sports) { network in
                // "Find channel": show the channels whose names match the game's TV network.
                live.selectedCategory = LiveStore.allId
                live.search = network
                section = .live
            }
        case .history:
            HistoryView(api: api) { item in
                if let ch = live.channels.first(where: { $0.id == item.streamId }) {
                    live.play(ch); section = .live
                }
            }
        case .settings: SettingsView(api: api, live: live)
        }
    }

    /// Tabs across the top: logo on the left, sections in the middle, server ping and clock on the right.
    private var topBar: some View {
        HStack(spacing: 0) {
            HStack(spacing: 10) {
                Image(nsImage: NSApp.applicationIconImage).resizable().frame(width: 30, height: 30)
                Text("ATV").font(.system(size: 15, weight: .heavy)).tracking(4)
            }
            .frame(width: 200, alignment: .leading)
            Spacer(minLength: 0)
            HStack(spacing: 6) {
                ForEach(AppSection.allCases) { s in
                    let on = section == s
                    Button { withAnimation(.snappy(duration: 0.2)) { section = s } } label: {
                        VStack(spacing: 5) {
                            Text(s.rawValue)
                                .font(.system(size: 14, weight: on ? .bold : .medium))
                                .foregroundStyle(on ? Theme.text : Theme.textDim)
                                .lineLimit(1).fixedSize()
                            Capsule().fill(on ? AnyShapeStyle(Theme.gradient) : AnyShapeStyle(Color.clear))
                                .frame(width: 26, height: 3)
                        }
                        .padding(.horizontal, 10).padding(.top, 8)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .help(s.rawValue)
                    .keyboardShortcut(KeyEquivalent(Character(String(AppSection.allCases.firstIndex(of: s)! + 1))), modifiers: .command)
                }
            }
            Spacer(minLength: 0)
            HStack(spacing: 12) {
                if let ms = live.serverPing { PingPill(ms: ms) }
                TimelineView(.everyMinute) { ctx in
                    Text(Fmt.time(ctx.date)).font(.system(size: 15, weight: .bold).monospacedDigit())
                }
            }
            .frame(width: 200, alignment: .trailing)
        }
        .padding(.horizontal, 28)
        .frame(height: 56)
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
