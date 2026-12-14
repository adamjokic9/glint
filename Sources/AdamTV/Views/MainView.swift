import SwiftUI

enum AppSection: String, CaseIterable, Identifiable {
    case live = "Live TV", guide = "TV Guide", movies = "Movies", series = "Series", history = "History"
    var id: String { rawValue }
    var icon: String {
        switch self {
        case .live: return "dot.radiowaves.left.and.right"
        case .guide: return "calendar.day.timeline.left"
        case .movies: return "film"
        case .series: return "play.square.stack"
        case .history: return "clock.arrow.circlepath"
        }
    }
}

struct MainView: View {
    let api: XtreamAPI
    @StateObject private var library = Library()
    @StateObject private var playback = Playback()
    @EnvironmentObject var session: Session
    @StateObject private var live: LiveStore
    @State private var section: AppSection = .live

    init(api: XtreamAPI) {
        self.api = api
        _live = StateObject(wrappedValue: LiveStore(api: api))
    }

    var body: some View {
        HStack(spacing: 0) {
            rail
            Divider().opacity(0.2)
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
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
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
        .onReceive(session.$account) { acc in live.maxConnections = Int(acc?.maxConnections ?? "") ?? 1 }
    }

    private var rail: some View {
        VStack(spacing: 6) {
            Image(nsImage: NSApp.applicationIconImage).resizable().frame(width: 44, height: 44)
                .padding(.top, 34).padding(.bottom, 18)
            ForEach(AppSection.allCases) { s in
                Button { section = s } label: {
                    VStack(spacing: 4) {
                        Image(systemName: s.icon).font(.system(size: 18))
                        Text(s.rawValue).font(.system(size: 10, weight: .medium))
                    }
                    .frame(width: 68, height: 56)
                    .foregroundStyle(section == s ? Theme.accent : Theme.textDim)
                    .background(section == s ? Theme.accentSoft : .clear, in: RoundedRectangle(cornerRadius: 12))
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .keyboardShortcut(KeyEquivalent(Character(String(AppSection.allCases.firstIndex(of: s)! + 1))), modifiers: .command)
            }
            Spacer()
        }
        .frame(width: 84)
        .background(Theme.surface)
    }
}
