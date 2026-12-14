import SwiftUI

enum AppSection: String, CaseIterable, Identifiable {
    case live = "Live", guide = "Guide", movies = "Movies", series = "Series", history = "History"
    var id: String { rawValue }
    var icon: String {
        switch self {
        case .live: return "dot.radiowaves.left.and.right"
        case .guide: return "calendar.day.timeline.left"
        case .movies: return "film"
        case .series: return "play.square.stack"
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
    @State private var section: AppSection = {
        switch AppSettings.shared.startupScreen {
        case "guide": return .guide
        case "movies": return .movies
        case "series": return .series
        case "history": return .history
        default: return .live
        }
    }()

    init(api: XtreamAPI) {
        self.api = api
        _live = StateObject(wrappedValue: LiveStore(api: api))
    }

    var body: some View {
        HStack(spacing: 0) {
            rail
                .padding(.leading, 14).padding(.vertical, 14)
            Group {
                switch section {
                case .live: LiveView(store: live)
                case .guide: GuideView(store: live) { ch in live.play(ch); section = .live }
                case .movies: MoviesView(api: api)
                case .series: SeriesView(api: api)
                case .history: HistoryView(api: api) { item in
                    if let ch = live.channels.first(where: { $0.id == item.streamId }) {
                        live.play(ch); section = .live
                    }
                }
                case .settings: SettingsView(api: api, live: live)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background(GlowBackground())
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
        .task(id: settings.refreshHours) {
            // Optional automatic playlist update while the app is open.
            guard settings.refreshHours > 0 else { return }
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(Double(settings.refreshHours) * 3600))
                if Task.isCancelled { break }
                await live.load(force: true)
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: .openSettings)) { _ in section = .settings }
        .onReceive(session.$account) { acc in live.maxConnections = Int(acc?.maxConnections ?? "") ?? 1 }
    }

    private var rail: some View {
        VStack(spacing: 10) {
            Image(nsImage: NSApp.applicationIconImage).resizable().frame(width: 50, height: 50)
                .padding(.top, 22).padding(.bottom, 14)
            ForEach(AppSection.allCases) { s in
                let on = section == s
                Button { withAnimation(.snappy(duration: 0.2)) { section = s } } label: {
                    VStack(spacing: 4) {
                        Image(systemName: s.icon).font(.system(size: 17, weight: .semibold))
                        Text(s.rawValue).font(.system(size: 10, weight: .semibold))
                    }
                    .frame(width: 70, height: 56)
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
                .keyboardShortcut(KeyEquivalent(Character(String(AppSection.allCases.firstIndex(of: s)! + 1))), modifiers: .command)
            }
            Spacer()
        }
        .frame(width: 88)
        .frame(maxHeight: .infinity)
        .card(radius: 24)
    }
}
