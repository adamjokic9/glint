import SwiftUI

enum LiveDot {
    static let red = Color(red: 1, green: 0.3, blue: 0.38)
}

/// Sports: a live-scores ticker, leagues on the left, and the day's games as cards.
/// Click a card for the box score, favourites and the teams' next games.
struct SportsView: View {
    @ObservedObject var store: SportsStore
    @ObservedObject var live: LiveStore
    /// Play a channel full screen; the backups are tried in turn if it doesn't start.
    var onPlay: (Channel, [Channel]) -> Void
    /// Show the Live TV channels for a TV network (when nothing better is found).
    var onFind: (String) -> Void
    /// Open these channels in Multiview.
    var onMultiview: ([Channel]) -> Void
    @EnvironmentObject var settings: AppSettings
    @AppStorage("sportsLeague") private var selected = SportsView.allId
    /// Game whose channel is being looked up.
    @State private var finding: String?
    @State private var choice: GameChoice?
    @State private var detail: SportsGame?
    @State private var standings: League?
    @State private var openingMulti = false

    struct GameChoice: Identifiable {
        let game: SportsGame
        let matches: [GameMatch]
        var id: String { game.id }
    }

    static let allId = "all"
    static let favId = "fav"
    private static let dayFormat: DateFormatter = { let f = DateFormatter(); f.dateFormat = "EEE MMM d"; return f }()

    private var leagues: [League] { League.all.filter { !settings.sportsOff.contains($0.id) } }
    private var current: League? { League.byId[selected].flatMap { leagues.contains($0) ? $0 : nil } }

    var body: some View {
        HStack(alignment: .top, spacing: 16) {
            CategorySidebar(items: sidebarItems, selected: $selected)
                .frame(width: 220)
            VStack(alignment: .leading, spacing: 0) {
                ScoreTicker(games: store.tickerGames) { detail = $0 }
                header.padding(.top, 18).padding(.bottom, 14)
                content
                if !store.multi.isEmpty { multiBar }
            }
            .frame(minWidth: 0, maxWidth: .infinity)
        }
        .padding(.horizontal, 20).padding(.top, 32).padding(.bottom, 16)
        .onAppear {
            store.visible = true
            if current == nil && selected != Self.favId { selected = Self.allId }
            if let g = store.pendingWatch { store.pendingWatch = nil; watch(g, choose: false) }
        }
        .onDisappear { store.visible = false }
        .onChange(of: store.pendingWatch) { _, g in
            if let g { store.pendingWatch = nil; watch(g, choose: false) }
        }
        .sheet(item: $choice) { c in
            GameChannelPicker(choice: c, onPlay: { ch in
                choice = nil
                // Let the sheet close before leaving Sports for the full-screen player.
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) { onPlay(ch, []) }
            },
                              onFind: { n in choice = nil; onFind(n) }, onCancel: { choice = nil })
        }
        .sheet(item: $detail) { g in
            GameDetailView(game: g, store: store,
                           onWatch: { choose in detail = nil; watch(g, choose: choose) },
                           onClose: { detail = nil })
                .environmentObject(settings)
        }
        .sheet(item: $standings) { l in
            StandingsView(league: l, store: store) { standings = nil }
        }
    }

    /// Watch: play the channel showing the game, or offer a short list when we can't be sure.
    private func watch(_ game: SportsGame, choose: Bool) {
        guard finding == nil else { return }
        finding = game.id
        Task {
            var matches = await live.findChannels(for: game)
            // Only play a channel that is on the air right now; dead event channels go last.
            if game.state != .final { matches = await live.verifyStreams(matches) }
            finding = nil
            if !choose, let best = matches.first, best.score >= GameMatch.sure, best.streaming != false {
                let backups = matches.dropFirst().filter { $0.score >= 40 && $0.streaming != false }.prefix(3).map(\.channel)
                onPlay(best.channel, Array(backups))
            } else {
                choice = GameChoice(game: game, matches: matches)
            }
        }
    }


    private func toggleMulti(_ g: SportsGame) {
        if let i = store.multi.firstIndex(where: { $0.id == g.id }) { store.multi.remove(at: i) }
        else if store.multi.count < MultiViewModel.maxTiles { store.multi.append(g) }
    }

    /// Finds a channel for each picked game and opens them together.
    private func openMulti() {
        guard !openingMulti else { return }
        openingMulti = true
        Task {
            var chans: [Channel] = []
            for g in store.multi {
                if let m = await live.findChannels(for: g).first, !chans.contains(m.channel) { chans.append(m.channel) }
            }
            openingMulti = false
            if chans.isEmpty { return }
            store.multi = []
            onMultiview(chans)
        }
    }

    private var multiBar: some View {
        HStack(spacing: 10) {
            Image(systemName: "rectangle.split.2x2").foregroundStyle(Theme.accent)
            Text(store.multi.map { "\($0.away.abbr)–\($0.home.abbr)" }.joined(separator: ", "))
                .font(.system(size: 12.5, weight: .semibold)).lineLimit(1)
            Spacer()
            Button("Clear") { store.multi = [] }.buttonStyle(.plain).foregroundStyle(Theme.textDim)
            Button { openMulti() } label: {
                HStack(spacing: 6) {
                    if openingMulti { ProgressView().controlSize(.mini).tint(.white) }
                    Text(openingMulti ? "Finding channels…" : "Open Multiview (\(store.multi.count))")
                }
                .font(.system(size: 12.5, weight: .bold)).foregroundStyle(.white)
                .padding(.horizontal, 12).padding(.vertical, 6)
                .background(Theme.gradient, in: RoundedRectangle(cornerRadius: 9))
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 14).padding(.vertical, 8)
        .card(radius: 12, highlighted: true)
        .padding(.top, 8)
    }

    private var favGames: [SportsGame] { leagues.flatMap { store.games($0.id) }.filter { store.isFavorite($0) } }

    private var sidebarItems: [CategorySidebar.Item] {
        let all = leagues.flatMap { store.games($0.id) }
        var items = [CategorySidebar.Item(id: Self.allId, name: "All sports", count: all.isEmpty ? nil : all.count,
                                          icon: "sportscourt", live: all.filter { $0.state == .live }.count)]
        if !store.favorites.isEmpty {
            let f = favGames
            items.append(.init(id: Self.favId, name: "My teams", count: f.isEmpty ? nil : f.count, icon: "star.fill",
                               live: f.filter { $0.state == .live }.count))
        }
        for l in leagues {
            let g = store.games(l.id)
            items.append(.init(id: l.id, name: l.name, count: g.isEmpty ? nil : g.count, icon: l.icon,
                               imageURL: store.leagueLogos[l.id], live: g.filter { $0.state == .live }.count))
        }
        return items
    }

    private var shown: [SportsGame] {
        if let current { return store.games(current.id) }
        if selected == Self.favId { return favGames }
        return leagues.flatMap { store.games($0.id) }
    }

    private var title: String {
        current?.name ?? (selected == Self.favId ? "My teams" : "All sports")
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
                    Text(title).font(.system(size: 28, weight: .heavy)).tracking(-0.5)
                    Text((store.dayOffset == 0 ? "Today · " : "Tomorrow · ") + Self.dayFormat.string(from: SportsStore.date(store.dayOffset)))
                        .font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.textDim)
                }
                Text(parts.joined(separator: " · ")).font(.system(size: 12.5)).foregroundStyle(Theme.textDim)
            }
            Spacer()
            if let current {
                Button { standings = current } label: { Label("Standings", systemImage: "list.number") }
                    .buttonStyle(.plain).foregroundStyle(Theme.textDim).padding(.trailing, 10)
            }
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
        } else if selected == Self.favId {
            let f = store.sortedForYou(favGames)
            if f.isEmpty {
                message("None of your teams play \(store.dayOffset == 0 ? "today" : "tomorrow")",
                        "Click a game and press the star next to a team to add it.")
            } else {
                ScrollView { grid(f, showLeague: true).padding(.bottom, 20) }.scrollIndicators(.never)
            }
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
                ScrollView { grid(store.sortedForYou(store.games(current.id)), showLeague: false).padding(.bottom, 20) }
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
                        let f = store.sortedForYou(favGames)
                        if !f.isEmpty {
                            VStack(alignment: .leading, spacing: 10) {
                                Label("My teams", systemImage: "star.fill")
                                    .font(.system(size: 12, weight: .heavy)).tracking(0.6).textCase(.uppercase)
                                    .foregroundStyle(Theme.label)
                                grid(f, showLeague: true)
                            }
                        }
                        ForEach(withGames) { l in
                            VStack(alignment: .leading, spacing: 10) {
                                Button { selected = l.id } label: {
                                    HStack(spacing: 8) {
                                        if let logo = store.leagueLogos[l.id] {
                                            RemoteImage(url: logo, maxPixel: 64).frame(width: 22, height: 22)
                                        } else {
                                            Image(systemName: l.icon)
                                        }
                                        Text(l.name)
                                    }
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
                GameCard(game: g, showLeague: showLeague, leagueLogo: store.leagueLogos[g.league], finding: finding == g.id,
                         favorite: store.isFavorite(g), inMulti: store.multi.contains { $0.id == g.id },
                         onOpen: { detail = g }, onMulti: { toggleMulti(g) }) { choose in watch(g, choose: choose) }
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
    var leagueLogo: String? = nil
    var finding = false
    var favorite = false
    var inMulti = false
    var onOpen: () -> Void = {}
    var onMulti: () -> Void = {}
    /// Watch the game; true = show the list of channels instead of playing the best one.
    var onWatch: (Bool) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                if let leagueLogo { RemoteImage(url: leagueLogo, maxPixel: 40).frame(width: 14, height: 14) }
                Text(League.byId[game.league]?.short ?? "").font(.system(size: 10.5, weight: .heavy)).tracking(0.8)
                    .foregroundStyle(Theme.label)
                if favorite { Image(systemName: "star.fill").font(.system(size: 9)).foregroundStyle(.yellow) }
                if inMulti { Image(systemName: "rectangle.split.2x2.fill").font(.system(size: 10)).foregroundStyle(Theme.accent) }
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
                        Button(inMulti ? "Remove from Multiview" : "Add to Multiview") { onMulti() }
                    }
                }
            }
            .frame(minHeight: 26)
        }
        .padding(.horizontal, 16).padding(.vertical, 13)
        .card(radius: 16, highlighted: game.state == .live)
        .contentShape(RoundedRectangle(cornerRadius: 16))
        .onTapGesture(perform: onOpen)
        .contextMenu {
            Button("Box score and teams…", action: onOpen)
            if game.state != .final {
                Button("Watch") { onWatch(false) }
                Button("Choose channel…") { onWatch(true) }
                Button(inMulti ? "Remove from Multiview" : "Add to Multiview", action: onMulti)
            }
        }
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
                    // minWidth 0: the scrolling row is wider than the window (a busy night has
                    // dozens of games) and must never widen the ticker, or the whole Sports
                    // layout grows past the window.
                    .frame(minWidth: 0, maxWidth: .infinity, alignment: .leading)
                    .clipped()
                    .background(GeometryReader { g in Color.clear.preference(key: BoxWidth.self, value: g.size.width) })
                    .onPreferenceChange(RowWidth.self) { rowWidth = $0 }
                    .onPreferenceChange(BoxWidth.self) { boxWidth = $0 }
                }
            }
        }
        .frame(minWidth: 0, maxWidth: .infinity)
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
                                    if m.streaming == false {
                                        Text("Not streaming now").font(.system(size: 10.5, weight: .bold))
                                            .padding(.horizontal, 8).padding(.vertical, 3)
                                            .background(Theme.surfaceHigh, in: Capsule()).foregroundStyle(Theme.textDim)
                                    } else if m.score >= GameMatch.sure {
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
