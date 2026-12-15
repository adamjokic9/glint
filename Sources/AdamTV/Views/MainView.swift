import SwiftUI

enum AppSection: String, CaseIterable, Identifiable {
    case live = "Live TV Guide", movies = "Movies", series = "Series", history = "History", settings = "Settings"
    var id: String { rawValue }
    var icon: String {
        switch self {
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
        default: return .live
        }
    }()

    /// Accordion: the main menu shrinks to icons while you're in the groups or content.
    @State private var railCompact = false
    @State private var liveStartedFullScreen = false
    private var compact: Bool { settings.collapseSidebars && railCompact }

    init(api: XtreamAPI) {
        self.api = api
        _live = StateObject(wrappedValue: LiveStore(api: api))
    }

    var body: some View {
        HStack(spacing: 0) {
            if !(live.fullScreen && section == .live) {
            rail
                .id(settings.palette)
                .padding(.leading, 14).padding(.vertical, 14)
                .onHover { inside in
                    if inside && railCompact { withAnimation(.snappy(duration: 0.25)) { railCompact = false } }
                }
            }
            content
            // New colours redraw everything (Settings keeps its own state while you pick them).
            .id(section == .settings ? Palette.standard : settings.palette)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .ignoresSafeArea(.all, edges: live.fullScreen ? .all : [])
            .onHover { inside in
                if inside && !railCompact && section != .settings {
                    withAnimation(.snappy(duration: 0.25)) { railCompact = true }
                }
            }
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

    private var rail: some View {
        VStack(spacing: 10) {
            Image(nsImage: NSApp.applicationIconImage).resizable()
                .frame(width: compact ? 34 : 50, height: compact ? 34 : 50)
                .padding(.top, 22).padding(.bottom, 14)
            ForEach(AppSection.allCases) { s in
                let on = section == s
                Button { withAnimation(.snappy(duration: 0.2)) { section = s } } label: {
                    VStack(spacing: 4) {
                        Image(systemName: s.icon).font(.system(size: 17, weight: .semibold))
                        if !compact {
                            Text(s.rawValue).font(.system(size: 9.5, weight: .semibold))
                                .multilineTextAlignment(.center).lineLimit(2).fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    .frame(width: compact ? 42 : 72, height: compact ? 42 : 60)
                    .foregroundStyle(on ? .white : Theme.textDim)
                    .background {
                        if on {
                            RoundedRectangle(cornerRadius: 16).fill(Theme.gradient)
                                .shadow(color: Theme.violet.opacity(0.45), radius: 12, y: 6)
                        }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .help(s.rawValue)
                .keyboardShortcut(KeyEquivalent(Character(String(AppSection.allCases.firstIndex(of: s)! + 1))), modifiers: .command)
            }
            Spacer()
        }
        .frame(width: compact ? 56 : 88)
        .frame(maxHeight: .infinity)
        .card(radius: 24)
    }
}
