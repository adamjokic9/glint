import SwiftUI

enum LiveDot {
    static let red = Color(red: 1, green: 0.3, blue: 0.38)
}

/// Sports: a live-scores ticker, leagues on the left, and the day's games as cards.
struct SportsView: View {
    @ObservedObject var store: SportsStore
    @ObservedObject var live: LiveStore
    /// Play a channel full screen.
    var onPlay: (Channel) -> Void
    /// Show the Live TV channels for a TV network (when nothing better is found).
    var onFind: (String) -> Void
    @EnvironmentObject var settings: AppSettings
    @AppStorage("sportsLeague") private var selected = SportsView.allId
    /// Game whose channel is being looked up.
    @State private var finding: String?
    @State private var choice: GameChoice?

    struct GameChoice: Identifiable {
        let game: SportsGame
        let matches: [GameMatch]
        var id: String { game.id }
    }

    static let allId = "all"
    private static let dayFormat: DateFormatter = { let f = DateFormatter(); f.dateFormat = "EEE MMM d"; return f }()

    private var leagues: [League] { League.all.filter { !settings.sportsOff.contains($0.id) } }
    private var current: League? { League.byId[selected].flatMap { leagues.contains($0) ? $0 : nil } }

    var body: some View {
        HStack(alignment: .top, spacing: 16) {
            CategorySidebar(items: sidebarItems, selected: $selected)
                .frame(width: 220)
            VStack(alignment: .leading, spacing: 0) {
                ScoreTicker(games: store.tickerGames) { selected = $0.league }
                header.padding(.top, 18).padding(.bottom, 14)
                content
            }
        }
        .padding(.horizontal, 20).padding(.top, 32).padding(.bottom, 16)
        .task { await store.run() }
        .onAppear { if current == nil { selected = Self.allId } }
        .sheet(item: $choice) { c in
            GameChannelPicker(choice: c, onPlay: { ch in choice = nil; onPlay(ch) },
                              onFind: { n in choice = nil; onFind(n) }, onCancel: { choice = nil })
        }
    }

    /// Watch: play the channel showing the game, or offer a short list when we can't be sure.
    private func watch(_ game: SportsGame, choose: Bool) {
        guard finding == nil else { return }
        finding = game.id
        Task {
            let matches = await live.findChannels(for: game)
            finding = nil
            if !choose, let best = matches.first, best.score >= GameMatch.sure {
                onPlay(best.channel)
            } else {
                choice = GameChoice(game: game, matches: matches)
            }
        }
    }

    private var sidebarItems: [CategorySidebar.Item] {
        let all = leagues.flatMap { store.games($0.id) }
        var items = [CategorySidebar.Item(id: Self.allId, name: "All sports", count: all.isEmpty ? nil : all.count,
                                          icon: "sportscourt", live: all.filter { $0.state == .live }.count)]
        for l in leagues {
            let g = store.games(l.id)
            items.append(.init(id: l.id, name: l.name, count: g.isEmpty ? nil : g.count, icon: l.icon,
                               live: g.filter { $0.state == .live }.count))
        }
        return items
    }

    private var shown: [SportsGame] {
        if let current { return store.games(current.id) }
        return leagues.flatMap { store.games($0.id) }
    }

    private var header: some View {
        let g = shown
        let live = g.filter { $0.state == .live }.count
        let pre = g.filter { $0.state == .pre }.count
        let fin = g.filter { $0.state == .final }.count
        var parts: [String] = []
        if live > 0 { parts.append("\(live) live") }
        if pre > 0 { parts.append("\(pre) upcoming") }
        if fin > 0 { parts.append("\(fin) final") }
        if let u = store.updated { parts.append("updated \(Fmt.time(u))") }
        return HStack(alignment: .bottom) {
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Text(current?.name ?? "All sports").font(.system(size: 28, weight: .heavy)).tracking(-0.5)
                    Text((store.dayOffset == 0 ? "Today · " : "Tomorrow · ") + Self.dayFormat.string(from: SportsStore.date(store.dayOffset)))
                        .font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.textDim)
                }
                Text(parts.joined(separator: " · ")).font(.system(size: 12.5)).foregroundStyle(Theme.textDim)
            }
            Spacer()
            Button { Task { await store.refreshNow() } } label: { Image(systemName: "arrow.clockwise") }
                .buttonStyle(.plain).foregroundStyle(Theme.textDim).help("Update scores now")
                .padding(.trailing, 8)
            Picker("", selection: $store.dayOffset) {
                Text("Today").tag(0); Text("Tomorrow").tag(1)
            }
            .pickerStyle(.segmented).labelsHidden().frame(width: 190)
        }
    }

    @ViewBuilder private var content: some View {
        if leagues.isEmpty {
            message("All leagues are switched off", "Turn some on in Settings > Sports.")
        } else if let current {
            if !store.isLoaded(current.id) {
                if store.hasFailed(current.id) {
                    message("Couldn't load \(current.name) scores", "Check your internet connection. Trying again shortly.")
                } else {
                    ProgressView().controlSize(.small).frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            } else if store.games(current.id).isEmpty {
                message("No \(current.name) games \(store.dayOffset == 0 ? "today" : "tomorrow")", nil)
            } else {
                ScrollView { grid(store.games(current.id), showLeague: false).padding(.bottom, 20) }
                    .scrollIndicators(.never)
            }
        } else {
            let withGames = leagues.filter { !store.games($0.id).isEmpty }
            if withGames.isEmpty {
                if leagues.allSatisfy({ store.isLoaded($0.id) || store.hasFailed($0.id) }) {
                    message("No games \(store.dayOffset == 0 ? "today" : "tomorrow") in your leagues", nil)
                } else {
                    ProgressView().controlSize(.small).frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            } else {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 22) {
                        ForEach(withGames) { l in
                            VStack(alignment: .leading, spacing: 10) {
                                Button { selected = l.id } label: {
                                    Label(l.name, systemImage: l.icon)
                                        .font(.system(size: 12, weight: .heavy)).tracking(0.6).textCase(.uppercase)
                                        .foregroundStyle(Theme.label)
                                }
                                .buttonStyle(.plain)
                                grid(store.games(l.id), showLeague: false)
                            }
                        }
                    }
                    .padding(.bottom, 20)
                }
                .scrollIndicators(.never)
            }
        }
    }

    private func grid(_ games: [SportsGame], showLeague: Bool) -> some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 270), spacing: 14)], spacing: 14) {
            ForEach(games) { g in
                GameCard(game: g, showLeague: showLeague, finding: finding == g.id) { choose in watch(g, choose: choose) }
            }
        }
    }

    private func message(_ title: String, _ detail: String?) -> some View {
        VStack(spacing: 6) {
            Image(systemName: "sportscourt").font(.system(size: 30)).foregroundStyle(Theme.textDim).padding(.bottom, 6)
            Text(title).font(.headline)
            if let detail { Text(detail).font(.callout).foregroundStyle(Theme.textDim) }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

// MARK: - Game card

struct GameCard: View {
    let game: SportsGame
    var showLeague = false
    var finding = false
    /// Watch the game; true = show the list of channels instead of playing the best one.
    var onWatch: (Bool) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(League.byId[game.league]?.short ?? "").font(.system(size: 10.5, weight: .heavy)).tracking(0.8)
                    .foregroundStyle(Theme.label)
                Spacer()
                StatusBadge(game: game)
            }
            TeamRow(team: game.away, other: game.home, game: game)
            TeamRow(team: game.home, other: game.away, game: game)
            Divider().overlay(Theme.stroke).padding(.top, 2)
            HStack(spacing: 8) {
                Label(game.networks.isEmpty ? "No TV listed" : game.networks.joined(separator: ", "), systemImage: "tv")
                    .font(.system(size: 11.5)).foregroundStyle(Theme.textDim).lineLimit(1)
                Spacer(minLength: 4)
                if game.state != .final {
                    Button { onWatch(false) } label: {
                        HStack(spacing: 5) {
                            if finding { ProgressView().controlSize(.mini).tint(.white) } else { Image(systemName: "play.fill") }
                            Text(finding ? "Finding…" : "Watch")
                        }
                        .font(.system(size: 11.5, weight: .bold)).foregroundStyle(.white)
                        .padding(.horizontal, 10).padding(.vertical, 5)
                        .background(Theme.gradient, in: RoundedRectangle(cornerRadius: 8))
                    }
                    .buttonStyle(.plain)
                    .help("Play the channel showing this game (right-click to choose)")
                    .contextMenu {
                        Button("Choose channel…") { onWatch(true) }
                    }
                }
            }
            .frame(minHeight: 26)
        }
        .padding(.horizontal, 16).padding(.vertical, 13)
        .card(radius: 16, highlighted: game.state == .live)
    }
}

private struct TeamRow: View {
    let team: SportsTeam
    let other: SportsTeam
    let game: SportsGame

    private var losing: Bool {
        guard game.state != .pre, let a = Int(team.score ?? ""), let b = Int(other.score ?? "") else { return false }
        return a < b
    }

    var body: some View {
        HStack(spacing: 10) {
            TeamLogo(team: team).frame(width: 30, height: 30)
            Text(team.name).font(.system(size: 15, weight: .bold)).lineLimit(1)
            if let r = team.record { Text(r).font(.system(size: 11)).foregroundStyle(Theme.textDim).lineLimit(1) }
            Spacer(minLength: 4)
            if game.state != .pre, let s = team.score {
                Text(s).font(.system(size: 22, weight: .heavy).monospacedDigit())
            }
        }
        .opacity(losing ? 0.55 : 1)
    }
}

private struct TeamLogo: View {
    let team: SportsTeam

    var body: some View {
        ZStack {
            Circle().fill(team.color.map { Color(hex: $0) } ?? Theme.surfaceHigh)
            Text(team.abbr).font(.system(size: 9, weight: .heavy)).foregroundStyle(.white).minimumScaleFactor(0.6)
            if let logo = team.logo {
                Circle().fill(Color.white.opacity(0.92))
                RemoteImage(url: logo, maxPixel: 80).padding(4)
            }
        }
        .clipShape(Circle())
        .overlay(Circle().stroke(Theme.stroke))
    }
}

struct StatusBadge: View {
    let game: SportsGame

    var body: some View {
        HStack(spacing: 5) {
            if game.state == .live { Circle().fill(LiveDot.red).frame(width: 6, height: 6) }
            Text(text).font(.system(size: 11, weight: .bold)).lineLimit(1)
        }
        .padding(.horizontal, 9).padding(.vertical, 3)
        .foregroundStyle(game.state == .live ? LiveDot.red : (game.state == .final ? Theme.textDim : Theme.text.opacity(0.85)))
        .background(game.state == .live ? LiveDot.red.opacity(0.16) : Theme.surfaceHigh, in: Capsule())
    }

    private var text: String {
        switch game.state {
        case .pre: return game.detail.localizedCaseInsensitiveContains("postpon") ? "Postponed" : Fmt.time(game.start)
        default: return game.detail
        }
    }
}

// MARK: - Ticker

/// Scrolling banner of today's scores. Hover to pause; click a game to open its league.
struct ScoreTicker: View {
    let games: [SportsGame]
    var onSelect: (SportsGame) -> Void

    @State private var rowWidth: CGFloat = 0
    @State private var boxWidth: CGFloat = 0
    @State private var origin = Date()
    @State private var pausedAt: Date?
    private let speed = 40.0   // points per second

    private var anyLive: Bool { games.contains { $0.state == .live } }
    private var scrolls: Bool { rowWidth > boxWidth && boxWidth > 0 }

    var body: some View {
        HStack(spacing: 0) {
            HStack(spacing: 7) {
                Circle().fill(.white).frame(width: 6, height: 6).opacity(anyLive ? 1 : 0.5)
                Text(anyLive ? "LIVE SCORES" : "TODAY").font(.system(size: 11, weight: .heavy)).tracking(0.8)
            }
            .foregroundStyle(.white)
            .padding(.horizontal, 14).frame(maxHeight: .infinity)
            .background(Theme.gradient)

            Group {
                if games.isEmpty {
                    Text("No games today in your leagues").font(.system(size: 12.5)).foregroundStyle(Theme.textDim)
                        .padding(.leading, 14)
                        .frame(maxWidth: .infinity, alignment: .leading)
                } else {
                    TimelineView(.animation(minimumInterval: 1.0 / 30, paused: !scrolls || pausedAt != nil)) { ctx in
                        let t = (pausedAt ?? ctx.date).timeIntervalSince(origin)
                        let x = scrolls ? CGFloat((t * speed).truncatingRemainder(dividingBy: Double(rowWidth))) : 0
                        HStack(spacing: 0) {
                            row.background(GeometryReader { g in Color.clear.preference(key: RowWidth.self, value: g.size.width) })
                            if scrolls { row }
                        }
                        .fixedSize()
                        .offset(x: -x)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .clipped()
                    .background(GeometryReader { g in Color.clear.preference(key: BoxWidth.self, value: g.size.width) })
                    .onPreferenceChange(RowWidth.self) { rowWidth = $0 }
                    .onPreferenceChange(BoxWidth.self) { boxWidth = $0 }
                }
            }
        }
        .frame(height: 40)
        .background(Theme.gradientSoft)
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(Theme.violet.opacity(0.45)))
        .onHover { inside in
            if inside { pausedAt = Date() } else if let p = pausedAt { origin += Date().timeIntervalSince(p); pausedAt = nil }
        }
    }

    private var row: some View {
        HStack(spacing: 0) {
            ForEach(games) { g in
                item(g)
                    .padding(.horizontal, 18)
                    .overlay(alignment: .trailing) { Rectangle().fill(Theme.stroke).frame(width: 1, height: 18) }
                    .contentShape(Rectangle())
                    .onTapGesture { onSelect(g) }
            }
        }
    }

    private func item(_ g: SportsGame) -> some View {
        HStack(spacing: 6) {
            Text(League.byId[g.league]?.short ?? "").font(.system(size: 10, weight: .heavy)).foregroundStyle(Theme.label)
            if g.state == .pre {
                Text("\(g.away.abbr) @ \(g.home.abbr)").font(.system(size: 13, weight: .semibold))
                Text(StatusBadgeText.pre(g)).font(.system(size: 11.5)).foregroundStyle(Theme.textDim)
            } else {
                Text("\(g.away.abbr) \(g.away.score ?? "")").font(.system(size: 13, weight: .semibold).monospacedDigit())
                Text("·").foregroundStyle(Theme.textDim)
                Text("\(g.home.abbr) \(g.home.score ?? "")").font(.system(size: 13, weight: .semibold).monospacedDigit())
                Text(g.state == .live ? "● " + g.detail : g.detail)
                    .font(.system(size: 11.5, weight: g.state == .live ? .bold : .regular))
                    .foregroundStyle(g.state == .live ? LiveDot.red : Theme.textDim)
            }
        }
        .lineLimit(1)
    }

    private struct RowWidth: PreferenceKey {
        static let defaultValue: CGFloat = 0
        static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = max(value, nextValue()) }
    }
    private struct BoxWidth: PreferenceKey {
        static let defaultValue: CGFloat = 0
        static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = max(value, nextValue()) }
    }
}

private enum StatusBadgeText {
    static func pre(_ g: SportsGame) -> String {
        g.detail.localizedCaseInsensitiveContains("postpon") ? "Postponed" : Fmt.time(g.start)
    }
}

// MARK: - Channel choice

/// Shown when no channel is certain to have the game: the likely ones, best first.
struct GameChannelPicker: View {
    let choice: SportsView.GameChoice
    var onPlay: (Channel) -> Void
    var onFind: (String) -> Void
    var onCancel: () -> Void

    var body: some View {
        let g = choice.game
        VStack(alignment: .leading, spacing: 14) {
            Text("\(g.away.name) at \(g.home.name)").font(.system(size: 20, weight: .heavy))
            Text(choice.matches.isEmpty
                 ? "No channel in your playlist seems to show this game."
                 : "Pick a channel. The ones whose guide lists this game are at the top.")
                .font(.callout).foregroundStyle(Theme.textDim)
            if !choice.matches.isEmpty {
                ScrollView {
                    VStack(spacing: 6) {
                        ForEach(choice.matches) { m in
                            Button { onPlay(m.channel) } label: {
                                HStack(spacing: 10) {
                                    RemoteImage(url: m.channel.logo, maxPixel: 80).frame(width: 34, height: 24)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(m.channel.name).font(.system(size: 13.5, weight: .semibold)).lineLimit(1)
                                        if let p = m.programme {
                                            Text(p).font(.caption).foregroundStyle(Theme.textDim).lineLimit(1)
                                        }
                                    }
                                    Spacer()
                                    if m.score >= GameMatch.sure {
                                        Text("Showing it").font(.system(size: 10.5, weight: .bold))
                                            .padding(.horizontal, 8).padding(.vertical, 3)
                                            .background(Theme.gradient, in: Capsule()).foregroundStyle(.white)
                                    }
                                    Image(systemName: "play.fill").foregroundStyle(Theme.accent)
                                }
                                .padding(.horizontal, 12).padding(.vertical, 8)
                                .card(radius: 10)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .frame(maxHeight: 360)
            }
            HStack {
                ForEach(g.networks.prefix(3), id: \.self) { n in
                    Button("Search \(n)") { onFind(n) }
                }
                Spacer()
                Button("Cancel", action: onCancel).keyboardShortcut(.cancelAction)
            }
        }
        .padding(24)
        .frame(width: 520)
        .background(GlowBackground())
    }
}
