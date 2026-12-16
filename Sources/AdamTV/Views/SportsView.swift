import SwiftUI

enum LiveDot {
    static let red = Color(red: 1, green: 0.3, blue: 0.38)
}

/// Sports, "Scoreboard" layout: a score strip across the top, league tabs and days, the games as
/// rows grouped by league, and a score bug on the right that follows the highlighted game (period
/// scores, the key stat, win probability, latest scoring play). Stats opens every advanced stat.
/// Everything sizes from the window: narrower windows drop secondary columns before anything is cut.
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
    /// Game whose full stats are open.
    @State private var detail: SportsGame?
    @State private var standings: League?
    @State private var openingMulti = false
    /// Game shown in the score bug.
    @State private var focusId: String?
    /// Box scores for the score bug, by game id.
    @State private var boxes: [String: BoxScore] = [:]
    @FocusState private var listFocused: Bool
    /// Building a Multiview: clicking a game adds or removes it, and nothing plays until it's opened.
    @State private var picking = false
    /// Games Multiview couldn't find a channel for.
    @State private var multiNote: String?

    struct GameChoice: Identifiable {
        let game: SportsGame
        let matches: [GameMatch]
        var id: String { game.id }
    }

    static let allId = "all"
    static let favId = "fav"
    /// Horse racing (channels from the playlist, not a scores feed). Switch off in Settings > Sports.
    static let racingId = "racing"
    private var racing: Bool { selected == Self.racingId && !settings.sportsOff.contains(Self.racingId) }
    /// Days offered: two back, today, four ahead.
    static let days = Array(-2...4)
    private static let dayFormat: DateFormatter = { let f = DateFormatter(); f.dateFormat = "EEE MMM d"; return f }()
    private static let weekday: DateFormatter = { let f = DateFormatter(); f.dateFormat = "EEE"; return f }()
    private static let dayNum: DateFormatter = { let f = DateFormatter(); f.dateFormat = "d"; return f }()

    private var leagues: [League] { League.all.filter { !settings.sportsOff.contains($0.id) } }
    private var current: League? { League.byId[selected].flatMap { leagues.contains($0) ? $0 : nil } }

    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            let bugW = min(max(300, w * 0.28), 440)
            VStack(alignment: .leading, spacing: 0) {
                ScoreStrip(games: store.tickerGames, selected: focusId, favorite: store.isFavorite) { g in
                    // A game from the strip: show today's games and put it in the score bug.
                    if store.dayOffset != 0 { store.dayOffset = 0 }
                    if racing || (current.map { $0.id != g.league } ?? false) { selected = Self.allId }
                    focusId = g.id
                }
                header(width: w).padding(.top, 14).padding(.bottom, 12)
                if racing {
                    RacingView(live: live, bugWidth: bugW, onPlay: onPlay)
                } else {
                HStack(alignment: .top, spacing: 16) {
                    VStack(spacing: 8) {
                        content(showInfo: w - bugW >= 820, showRecords: w - bugW >= 640)
                        if picking || !store.multi.isEmpty { multiBar }
                    }
                    .frame(minWidth: 0, maxWidth: .infinity, maxHeight: .infinity)
                    if let g = focusGame {
                        ScrollView {
                            ScoreBug(game: g, box: boxes[g.id], finding: finding == g.id,
                                     inMulti: store.multi.contains { $0.id == g.id }, reminder: store.hasReminder(g),
                                     onWatch: { watch(g, choose: $0) }, onMulti: { toggleMulti(g) },
                                     onRemind: { store.toggleReminder(g) }, onStats: { detail = g })
                                .padding(.bottom, 12)
                        }
                        .scrollIndicators(.never)
                        .frame(width: bugW)
                    }
                }
                .frame(maxHeight: .infinity)
                }
            }
            .padding(.horizontal, 20).padding(.top, 32).padding(.bottom, 16)
            .frame(width: w, height: geo.size.height)
            .background { tint.allowsHitTesting(false) }
            .overlay { statsOverlay(geo.size) }
        }
        .frame(minWidth: 0)
        .onAppear {
            store.visible = true
            if current == nil && selected != Self.favId && !racing { selected = Self.allId }
            if let g = store.pendingWatch { store.pendingWatch = nil; watch(g, choose: false) }
        }
        .onDisappear { store.visible = false }
        .onChange(of: store.pendingWatch) { _, g in
            if let g { store.pendingWatch = nil; watch(g, choose: false) }
        }
        // Box score for the score bug: shortly after a game is highlighted (arrowing past games
        // doesn't fetch each one), then every 30 s while it's on.
        .task(id: focusGame.map { "\($0.id)-\($0.state.rawValue)" }) {
            guard let g = focusGame else { return }
            try? await Task.sleep(for: .milliseconds(250))
            repeat {
                if Task.isCancelled { return }
                if let b = try? await ESPN.summary(g) { boxes[g.id] = b }
                if g.state != .live { break }
                try? await Task.sleep(for: .seconds(30))
            } while !Task.isCancelled
        }
        .animation(.easeInOut(duration: 0.35), value: focusGame?.id)
        .sheet(item: $choice) { c in
            GameChannelPicker(choice: c, onPlay: { ch in
                choice = nil
                // Let the sheet close before leaving Sports for the full-screen player.
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) { onPlay(ch, []) }
            },
                              onFind: { n in choice = nil; onFind(n) }, onCancel: { choice = nil })
        }
        .sheet(item: $standings) { l in
            StandingsView(league: l, store: store) { standings = nil }
        }
    }

    // MARK: Games

    private var favGames: [SportsGame] { leagues.flatMap { store.games($0.id) }.filter { store.isFavorite($0) } }

    struct GameSection: Identifiable {
        let id: String
        let title: String
        let league: League?
        let games: [SportsGame]
    }

    struct TabItem: Identifiable {
        let id: String
        let name: String
        let logo: String?
        let live: Int
    }

    /// Sections on screen, in order (title, league for the header button, games).
    private var sections: [GameSection] {
        if let current {
            return [GameSection(id: current.id, title: current.name, league: current, games: store.sortedForYou(store.games(current.id)))]
        }
        if selected == Self.favId {
            return leagues.compactMap { l in
                let g = store.sortedForYou(store.games(l.id).filter { store.isFavorite($0) })
                return g.isEmpty ? nil : GameSection(id: l.id, title: l.name, league: l, games: g)
            }
        }
        var out: [GameSection] = []
        let f = store.sortedForYou(favGames)
        if !f.isEmpty { out.append(GameSection(id: "fav", title: "My teams", league: nil, games: f)) }
        for l in leagues {
            let g = store.games(l.id)
            if !g.isEmpty { out.append(GameSection(id: l.id, title: l.name, league: l, games: g)) }
        }
        return out
    }

    /// Every game on screen once, top to bottom (for the arrow keys).
    private var ordered: [SportsGame] {
        var seen = Set<String>(), out: [SportsGame] = []
        for s in sections { for g in s.games where seen.insert(g.id).inserted { out.append(g) } }
        return out
    }

    /// The highlighted game (fresh from the scoreboard), or the first one on screen.
    private var focusGame: SportsGame? {
        let list = ordered
        if let id = focusId {
            if let g = list.first(where: { $0.id == id }) { return g }
            for l in leagues { if let g = store.games(l.id, day: 0).first(where: { $0.id == id }) { return g } }
        }
        return list.first
    }

    private func move(_ step: Int) {
        let list = ordered
        guard !list.isEmpty else { return }
        let i = list.firstIndex { $0.id == focusGame?.id } ?? 0
        focusId = list[max(0, min(list.count - 1, i + step))].id
    }

    /// Background tint in the highlighted game's team colours.
    private var tint: some View {
        let g = focusGame
        let a = g?.away.color.map { Color(hex: $0) } ?? Theme.cyan
        let h = g?.home.color.map { Color(hex: $0) } ?? Theme.violet
        let k = Palette.current.isLight ? 0.16 : 0.34
        return ZStack {
            RadialGradient(colors: [a.opacity(k), .clear], center: UnitPoint(x: 0.7, y: 0.22), startRadius: 0, endRadius: 560)
            RadialGradient(colors: [h.opacity(k * 0.85), .clear], center: UnitPoint(x: 1.0, y: 0.8), startRadius: 0, endRadius: 520)
        }
        .ignoresSafeArea()
    }

    // MARK: Watch and Multiview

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
            var missed: [String] = []
            for g in store.multi {
                // Prefer a channel that is on the air now, like Watch does.
                let all = await live.findChannels(for: g)
                let found = await live.verifyStreams(all).filter { !chans.contains($0.channel) }
                if let m = found.first(where: { $0.score >= 40 && $0.streaming != false }) ?? found.first { chans.append(m.channel) }
                else { missed.append("\(g.away.abbr)–\(g.home.abbr)") }
            }
            openingMulti = false
            multiNote = missed.isEmpty ? nil : "No channel found for " + missed.joined(separator: ", ")
            if chans.isEmpty { return }
            store.multi = []
            picking = false
            onMultiview(chans)
        }
    }

    private var multiBar: some View {
        HStack(spacing: 10) {
            Image(systemName: "rectangle.split.2x2").foregroundStyle(Theme.accent)
            VStack(alignment: .leading, spacing: 1) {
                Text(store.multi.isEmpty ? "Pick 2 to 4 games for Multiview"
                     : "Multiview: " + store.multi.map { "\($0.away.abbr)–\($0.home.abbr)" }.joined(separator: ", "))
                    .font(.system(size: 12.5, weight: .semibold)).lineLimit(1)
                Text(multiNote ?? (picking ? "Click games to add or remove them. Nothing plays until you open it." : "Click Multiview above to add more."))
                    .font(.system(size: 10.5)).foregroundStyle(multiNote == nil ? Theme.textDim : Color.yellow).lineLimit(1)
            }
            Spacer(minLength: 6)
            Button(picking ? "Cancel" : "Clear") { store.multi = []; picking = false; multiNote = nil }
                .buttonStyle(.plain).foregroundStyle(Theme.textDim)
            Button { openMulti() } label: {
                HStack(spacing: 6) {
                    if openingMulti { ProgressView().controlSize(.mini) }
                    Text(openingMulti ? "Finding channels…" : "Open Multiview (\(store.multi.count))")
                }
                .font(.system(size: 12.5, weight: .bold)).foregroundStyle(Theme.background)
                .padding(.horizontal, 12).padding(.vertical, 6)
                .background(Theme.text, in: RoundedRectangle(cornerRadius: 10))
            }
            .buttonStyle(.plain)
            .disabled(store.multi.count < 2 || openingMulti)
            .opacity(store.multi.count < 2 ? 0.45 : 1)
        }
        .padding(.leading, 14).padding(.trailing, 8).padding(.vertical, 7)
        .glass(radius: 16)
    }

    // MARK: Header

    private func dayWord(_ d: Int) -> String {
        switch d {
        case 0: return "today"
        case 1: return "tomorrow"
        case -1: return "yesterday"
        default: return "on " + Self.dayFormat.string(from: SportsStore.date(d))
        }
    }

    private func header(width w: CGFloat) -> some View {
        let g = sections.flatMap(\.games)
        let live = g.filter { $0.state == .live }.count
        let pre = g.filter { $0.state == .pre }.count
        let fin = g.filter { $0.state == .final }.count
        var parts: [String] = []
        if live > 0 { parts.append("\(live) live") }
        if pre > 0 { parts.append("\(pre) upcoming") }
        if fin > 0 { parts.append("\(fin) final") }
        if let u = store.updated { parts.append("updated \(Fmt.time(u))") }
        let fullDays = w >= 1180
        return HStack(alignment: .center, spacing: 14) {
            VStack(alignment: .leading, spacing: 2) {
                Text(racing ? "Horse Racing" : current?.name ?? (selected == Self.favId ? "My teams" : "Scores"))
                    .font(.system(size: 26, weight: .heavy)).tracking(-0.6).lineLimit(1)
                Text(racing ? "Racing channels in your playlist" : parts.joined(separator: " · ")).font(.system(size: 11.5)).foregroundStyle(Theme.textDim).lineLimit(1)
            }
            .fixedSize()
            leagueTabs.frame(minWidth: 120)
            Spacer(minLength: 0)
            if !racing {
            if fullDays { dayStrip } else { dayStepper }
            Button { picking.toggle(); multiNote = nil; if !picking { store.multi = [] } } label: {
                Label(w >= 1000 ? "Multiview" : "", systemImage: "rectangle.split.2x2").labelStyle(.titleAndIcon)
                    .font(.system(size: 12, weight: .bold)).padding(.horizontal, 11).frame(height: 32)
                    .foregroundStyle(picking ? Theme.background : Theme.text)
                    .background(picking ? Theme.text : .clear, in: RoundedRectangle(cornerRadius: 11))
                    .glass(radius: 11)
            }
            .buttonStyle(.plain).help(picking ? "Stop picking games" : "Pick games for Multiview without playing them")
            if let current, current.tsdb.isEmpty {
                Button { standings = current } label: {
                    Label(w >= 1000 ? "Standings" : "", systemImage: "list.number").labelStyle(.titleAndIcon)
                        .font(.system(size: 12, weight: .bold)).padding(.horizontal, 11).frame(height: 32)
                        .glass(radius: 11)
                }
                .buttonStyle(.plain).help("Standings")
            }
            }
            Button { Task { await store.refreshNow() } } label: {
                Image(systemName: "arrow.clockwise").font(.system(size: 12, weight: .bold)).frame(width: 32, height: 32).glass(radius: 11)
            }
            .buttonStyle(.plain).help("Update scores now")
        }
    }

    private var leagueTabs: some View {
        var items: [TabItem] = []
        let all = leagues.flatMap { store.games($0.id) }
        items.append(TabItem(id: Self.allId, name: "All", logo: nil, live: all.filter { $0.state == .live }.count))
        if !store.favorites.isEmpty {
            items.append(TabItem(id: Self.favId, name: "My teams", logo: nil, live: favGames.filter { $0.state == .live }.count))
        }
        for l in leagues {
            items.append(TabItem(id: l.id, name: l.short, logo: store.leagueLogos[l.id], live: store.games(l.id).filter { $0.state == .live }.count))
        }
        if !settings.sportsOff.contains(Self.racingId) {
            items.append(TabItem(id: Self.racingId, name: "Racing", logo: nil, live: 0))
        }
        return ScrollViewReader { proxy in
            ScrollView(.horizontal) {
                HStack(spacing: 3) {
                    ForEach(items) { it in
                        let on = it.id == selected || (it.id == Self.allId && current == nil && selected != Self.favId && !racing)
                        Button { selected = it.id } label: {
                            HStack(spacing: 5) {
                                if it.id == Self.favId { Image(systemName: "star.fill").font(.system(size: 9)).foregroundStyle(.yellow) }
                                if it.id == Self.racingId { Image(systemName: "figure.equestrian.sports").font(.system(size: 10)) }
                                if let logo = it.logo { RemoteImage(url: logo, maxPixel: 40).frame(width: 14, height: 14) }
                                Text(it.name).lineLimit(1)
                                if it.live > 0 { Text("●\(it.live)").font(.system(size: 9.5, weight: .bold)).foregroundStyle(LiveDot.red) }
                            }
                            .font(.system(size: 12.5, weight: on ? .bold : .semibold))
                            .foregroundStyle(on ? Theme.background : Theme.text.opacity(0.75))
                            .padding(.horizontal, 11).frame(height: 28)
                            .background(on ? Theme.text.opacity(0.92) : .clear, in: RoundedRectangle(cornerRadius: 10))
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .id(it.id)
                    }
                }
                .padding(3)
            }
            .scrollIndicators(.never)
            .glass(radius: 13)
            .mask(LinearGradient(stops: [.init(color: .black, location: 0), .init(color: .black, location: 0.9),
                                         .init(color: .black.opacity(0.25), location: 1)], startPoint: .leading, endPoint: .trailing))
            .onAppear { proxy.scrollTo(selected) }
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    private var dayStrip: some View {
        HStack(spacing: 2) {
            ForEach(Self.days, id: \.self) { d in
                let on = store.dayOffset == d
                let date = SportsStore.date(d)
                Button { store.dayOffset = d } label: {
                    VStack(spacing: 0) {
                        Text(d == 0 ? "TODAY" : Self.weekday.string(from: date).uppercased()).font(.system(size: 8.5, weight: .bold))
                        Text(Self.dayNum.string(from: date)).font(.system(size: 14, weight: .bold).monospacedDigit())
                    }
                    .foregroundStyle(on ? Theme.background : Theme.text.opacity(d == 0 ? 0.95 : 0.7))
                    .frame(width: 40, height: 34)
                    .background(on ? Theme.text.opacity(0.92) : .clear, in: RoundedRectangle(cornerRadius: 9))
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(3)
        .glass(radius: 12)
    }

    private var dayStepper: some View {
        let d = store.dayOffset
        let label = d == 0 ? "Today" : d == 1 ? "Tomorrow" : d == -1 ? "Yesterday"
            : Self.weekday.string(from: SportsStore.date(d)) + " " + Self.dayNum.string(from: SportsStore.date(d))
        return HStack(spacing: 2) {
            Button { store.dayOffset = max(Self.days.first!, d - 1) } label: {
                Image(systemName: "chevron.left").frame(width: 26, height: 28).contentShape(Rectangle())
            }
            .buttonStyle(.plain).disabled(d <= Self.days.first!)
            Text(label).font(.system(size: 12.5, weight: .bold)).foregroundStyle(Theme.background)
                .padding(.horizontal, 10).frame(height: 28)
                .background(Theme.text.opacity(0.92), in: RoundedRectangle(cornerRadius: 9))
                .onTapGesture { store.dayOffset = 0 }
            Button { store.dayOffset = min(Self.days.last!, d + 1) } label: {
                Image(systemName: "chevron.right").frame(width: 26, height: 28).contentShape(Rectangle())
            }
            .buttonStyle(.plain).disabled(d >= Self.days.last!)
        }
        .font(.system(size: 11, weight: .bold))
        .padding(3)
        .glass(radius: 12)
        .fixedSize()
    }

    // MARK: List

    @ViewBuilder private func content(showInfo: Bool, showRecords: Bool) -> some View {
        let secs = sections
        if leagues.isEmpty {
            message("All leagues are switched off", "Turn some on in Settings > Sports.")
        } else if !secs.isEmpty {
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 6) {
                        ForEach(secs) { s in
                            sectionHeader(s.title, league: s.league, count: s.games.count, star: s.id == "fav")
                            ForEach(s.games) { g in
                                GameRow(game: g, selected: g.id == focusGame?.id, showInfo: showInfo, showRecords: showRecords,
                                        finding: finding == g.id, favorite: store.isFavorite(g),
                                        inMulti: store.multi.contains { $0.id == g.id }, reminder: store.hasReminder(g),
                                        picking: picking,
                                        onSelect: {
                                            focusId = g.id; listFocused = true
                                            if picking, g.state != .final { toggleMulti(g) }
                                        },
                                        onStats: { detail = g }, onMulti: { toggleMulti(g) },
                                        onRemind: { store.toggleReminder(g) }) { choose in watch(g, choose: choose) }
                                    .id(s.id + ":" + g.id)
                            }
                        }
                    }
                    .padding(.bottom, 12)
                }
                .scrollIndicators(.never)
                .focusable()
                .focusEffectDisabled()
                .focused($listFocused)
                .onMoveCommand { dir in
                    switch dir {
                    case .up: move(-1)
                    case .down: move(1)
                    default: break
                    }
                }
                .onKeyPress(.return) {
                    if let g = focusGame {
                        if picking { if g.state != .final { toggleMulti(g) } }
                        else if g.state == .final { detail = g } else { watch(g, choose: false) }
                    }
                    return .handled
                }
                .onChange(of: focusId) { _, id in
                    guard let id, let s = secs.first(where: { $0.games.contains { $0.id == id } }) else { return }
                    withAnimation(.easeOut(duration: 0.2)) { proxy.scrollTo(s.id + ":" + id) }
                }
            }
        } else if selected == Self.favId {
            message(store.favorites.isEmpty ? "No teams yet" : "None of your teams play \(dayWord(store.dayOffset))",
                    "Open a game's stats and press the star next to a team to add it.")
        } else if let current {
            if store.hasFailed(current.id) {
                message("Couldn't load \(current.name) scores", "Check your internet connection. Trying again shortly.")
            } else if !store.isLoaded(current.id) {
                ProgressView().controlSize(.small).frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                message("No \(current.name) games \(dayWord(store.dayOffset))", nil)
            }
        } else if leagues.allSatisfy({ store.isLoaded($0.id) || store.hasFailed($0.id) }) {
            message("No games \(dayWord(store.dayOffset)) in your leagues", nil)
        } else {
            ProgressView().controlSize(.small).frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    private func sectionHeader(_ title: String, league: League?, count: Int, star: Bool) -> some View {
        HStack(spacing: 8) {
            if star { Image(systemName: "star.fill").foregroundStyle(.yellow) }
            if let league, let logo = store.leagueLogos[league.id] { RemoteImage(url: logo, maxPixel: 48).frame(width: 16, height: 16) }
            Button { if let league { selected = league.id } } label: {
                Text("\(title) · \(count) \(count == 1 ? "game" : "games")")
            }
            .buttonStyle(.plain).disabled(league == nil || current != nil)
            Spacer()
            if let league, league.tsdb.isEmpty {
                Button("Standings ›") { standings = league }.buttonStyle(.plain)
                    .font(.system(size: 11.5, weight: .bold)).foregroundStyle(Theme.text.opacity(0.8)).textCase(nil).tracking(0)
            }
        }
        .font(.system(size: 11, weight: .heavy)).tracking(0.7).textCase(.uppercase)
        .foregroundStyle(Theme.textDim)
        .padding(.horizontal, 6).padding(.top, 8).padding(.bottom, 2)
    }

    private func message(_ title: String, _ detail: String?) -> some View {
        VStack(spacing: 6) {
            Image(systemName: "sportscourt").font(.system(size: 30)).foregroundStyle(Theme.textDim).padding(.bottom, 6)
            Text(title).font(.headline)
            if let detail { Text(detail).font(.callout).foregroundStyle(Theme.textDim) }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    // MARK: Stats

    /// All the game's stats over Sports, sized to the window (never past its edges).
    @ViewBuilder private func statsOverlay(_ size: CGSize) -> some View {
        if let d = detail {
            ZStack {
                Color.black.opacity(0.45).ignoresSafeArea().onTapGesture { detail = nil }
                GameDetailView(game: d, store: store,
                               onWatch: { choose in detail = nil; watch(d, choose: choose) },
                               onClose: { detail = nil })
                    .environmentObject(settings)
                    .frame(width: max(320, min(size.width - 48, 1000)), height: max(320, size.height - 56))
                    .clipShape(RoundedRectangle(cornerRadius: 24))
                    .overlay(RoundedRectangle(cornerRadius: 24).stroke(Theme.text.opacity(0.18)))
                    .shadow(color: .black.opacity(0.4), radius: 30, y: 12)
            }
            .transition(.opacity)
        }
    }
}

// MARK: - Glass

extension View {
    /// Frosted card used by Sports.
    func glass(radius: CGFloat, on: Bool = false) -> some View {
        self
            .background(RoundedRectangle(cornerRadius: radius).fill(Theme.text.opacity(on ? 0.15 : 0.065)))
            .overlay(RoundedRectangle(cornerRadius: radius).strokeBorder(Theme.text.opacity(on ? 0.36 : 0.12), lineWidth: on ? 1.5 : 1))
    }
}

private func teamColor(_ t: SportsTeam, _ fallback: Color) -> Color { t.color.map { Color(hex: $0) } ?? fallback }

private func losing(_ team: SportsTeam, _ other: SportsTeam, _ g: SportsGame) -> Bool {
    guard g.state != .pre, let a = Int(team.score ?? ""), let b = Int(other.score ?? "") else { return false }
    return a < b
}

// MARK: - Score strip

/// Today's games as small score boxes. Click one to show it in the score bug.
struct ScoreStrip: View {
    let games: [SportsGame]
    let selected: String?
    let favorite: (SportsGame) -> Bool
    var onSelect: (SportsGame) -> Void

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal) {
                HStack(spacing: 0) {
                    if games.isEmpty {
                        Text("No games today in your leagues").font(.system(size: 12.5)).foregroundStyle(Theme.textDim)
                            .padding(.horizontal, 16).frame(height: 58)
                    }
                    ForEach(games) { g in
                        box(g).id(g.id)
                            .contentShape(Rectangle())
                            .onTapGesture { onSelect(g) }
                        Rectangle().fill(Theme.text.opacity(0.09)).frame(width: 1, height: 58)
                    }
                }
            }
            .scrollIndicators(.never)
            .onChange(of: selected) { _, id in if let id { withAnimation { proxy.scrollTo(id) } } }
        }
        .frame(minWidth: 0, maxWidth: .infinity)
        .frame(height: 58)
        .glass(radius: 16)
        .clipShape(RoundedRectangle(cornerRadius: 16))
    }

    private func box(_ g: SportsGame) -> some View {
        let on = g.id == selected
        return VStack(alignment: .leading, spacing: 1) {
            HStack {
                Text(g.state == .pre ? StatusBadgeText.pre(g) : g.detail)
                    .foregroundStyle(g.state == .live ? LiveDot.red : Theme.textDim)
                Spacer(minLength: 4)
                Text(League.byId[g.league]?.short ?? "").foregroundStyle(Theme.textDim)
            }
            .font(.system(size: 9.5, weight: .bold)).lineLimit(1)
            line(g.away, g.home, g, star: favorite(g))
            line(g.home, g.away, g, star: false)
        }
        .padding(.horizontal, 11)
        .frame(width: 136, height: 58)
        .background(on ? Theme.text.opacity(0.16) : .clear)
    }

    private func line(_ t: SportsTeam, _ o: SportsTeam, _ g: SportsGame, star: Bool) -> some View {
        HStack(spacing: 3) {
            if star { Image(systemName: "star.fill").font(.system(size: 8)).foregroundStyle(.yellow) }
            Text(t.abbr)
            Spacer(minLength: 2)
            if g.state != .pre { Text(t.score ?? "").monospacedDigit() }
        }
        .font(.system(size: 12.5, weight: .semibold)).lineLimit(1)
        .opacity(losing(t, o, g) ? 0.5 : 1)
    }
}

// MARK: - Game row

struct GameRow: View {
    let game: SportsGame
    let selected: Bool
    var showInfo = true
    var showRecords = true
    var finding = false
    var favorite = false
    var inMulti = false
    var reminder = false
    /// Picking games for Multiview: the button adds or removes instead of playing.
    var picking = false
    var onSelect: () -> Void
    var onStats: () -> Void
    var onMulti: () -> Void
    var onRemind: () -> Void
    /// Watch the game; true = show the list of channels instead of playing the best one.
    var onWatch: (Bool) -> Void

    @State private var hover = false

    var body: some View {
        HStack(spacing: 12) {
            status.frame(width: 84, alignment: .leading)
            VStack(alignment: .leading, spacing: 4) {
                team(game.away, game.home, star: favorite, multi: inMulti)
                team(game.home, game.away, star: false, multi: false)
            }
            .frame(minWidth: 0, maxWidth: .infinity, alignment: .leading)
            if game.state != .pre {
                VStack(alignment: .trailing, spacing: 4) {
                    score(game.away, game.home)
                    score(game.home, game.away)
                }
                .frame(width: 46, alignment: .trailing)
            }
            if showInfo {
                Label(game.networks.isEmpty ? "No TV listed" : game.networks.joined(separator: " · "), systemImage: "tv")
                    .font(.system(size: 11.5)).foregroundStyle(Theme.textDim).lineLimit(1)
                    .frame(minWidth: 0, maxWidth: 220, alignment: .leading)
            }
            buttons.frame(width: game.state == .pre ? 136 : 100, alignment: .trailing)
        }
        .padding(.horizontal, 14).padding(.vertical, 9)
        .glass(radius: 18, on: selected)
        .background(hover && !selected ? RoundedRectangle(cornerRadius: 18).fill(Theme.text.opacity(0.04)) : nil)
        .contentShape(RoundedRectangle(cornerRadius: 18))
        .onHover { hover = $0 }
        .onTapGesture(perform: onSelect)
        .contextMenu {
            Button("Stats and box score…", action: onStats)
            if game.state != .final {
                Button("Watch") { onWatch(false) }
                Button("Choose channel…") { onWatch(true) }
                Button(inMulti ? "Remove from Multiview" : "Add to Multiview", action: onMulti)
            }
            if game.state == .pre { Button(reminder ? "Remove reminder" : "Remind me", action: onRemind) }
        }
    }

    private var status: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 4) {
                if game.state == .live { Circle().fill(LiveDot.red).frame(width: 5, height: 5) }
                Text(game.state == .pre ? StatusBadgeText.pre(game) : game.detail)
            }
            .font(.system(size: 12, weight: .bold))
            .foregroundStyle(game.state == .live ? LiveDot.red : Theme.text.opacity(game.state == .final ? 0.6 : 0.85))
            .lineLimit(1).minimumScaleFactor(0.8)
            if game.state != .final, !game.networks.isEmpty, !showInfo {
                Text(game.networks.joined(separator: " · ")).font(.system(size: 10)).foregroundStyle(Theme.textDim).lineLimit(1)
            }
        }
    }

    private func team(_ t: SportsTeam, _ o: SportsTeam, star: Bool, multi: Bool) -> some View {
        HStack(spacing: 8) {
            SportsTeamLogo(team: t).frame(width: 22, height: 22)
            Text(t.name).font(.system(size: 15, weight: .bold)).lineLimit(1)
            if showRecords, let r = t.record { Text(r).font(.system(size: 11)).foregroundStyle(Theme.textDim).lineLimit(1).layoutPriority(-1) }
            if star { Image(systemName: "star.fill").font(.system(size: 10)).foregroundStyle(.yellow) }
            if multi { Image(systemName: "rectangle.split.2x2.fill").font(.system(size: 10)).foregroundStyle(Theme.accent) }
        }
        .opacity(losing(t, o, game) ? 0.55 : 1)
    }

    private func score(_ t: SportsTeam, _ o: SportsTeam) -> some View {
        Text(t.score ?? "").font(.system(size: 21, weight: .heavy).monospacedDigit())
            .frame(height: 22).opacity(losing(t, o, game) ? 0.45 : 1).lineLimit(1).minimumScaleFactor(0.7)
    }

    @ViewBuilder private var buttons: some View {
        HStack(spacing: 6) {
            if game.state == .pre {
                Button(action: onRemind) {
                    Image(systemName: reminder ? "bell.fill" : "bell").font(.system(size: 12, weight: .bold))
                        .foregroundStyle(reminder ? Color.yellow : Theme.text.opacity(0.75))
                        .frame(width: 32, height: 30).glass(radius: 10)
                }
                .buttonStyle(.plain).help(reminder ? "Remove reminder" : "Remind me when it starts")
            }
            if picking {
                Button { if game.state != .final { onMulti() } } label: {
                    HStack(spacing: 5) {
                        Image(systemName: inMulti ? "checkmark.circle.fill" : (game.state == .final ? "minus" : "plus")).font(.system(size: 10, weight: .bold))
                        Text(game.state == .final ? "Over" : (inMulti ? "Added" : "Add"))
                    }
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(inMulti ? Theme.background : Theme.text.opacity(game.state == .final ? 0.5 : 1))
                    .frame(width: 92, height: 30)
                    .background(inMulti ? AnyShapeStyle(Theme.text) : AnyShapeStyle(Theme.text.opacity(0.12)), in: RoundedRectangle(cornerRadius: 10))
                }
                .buttonStyle(.plain)
                .disabled(game.state == .final)
            } else if game.state == .final {
                Button(action: onStats) {
                    Text("Stats").font(.system(size: 12, weight: .bold)).foregroundStyle(Theme.text.opacity(0.8))
                        .frame(width: 92, height: 30).glass(radius: 10)
                }
                .buttonStyle(.plain)
            } else {
                Button { onWatch(false) } label: {
                    HStack(spacing: 5) {
                        if finding { ProgressView().controlSize(.mini) } else { Image(systemName: "play.fill").font(.system(size: 9)) }
                        Text(finding ? "Finding…" : "Watch")
                    }
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(selected ? Theme.background : Theme.text)
                    .frame(width: 92, height: 30)
                    .background(selected ? AnyShapeStyle(Theme.text) : AnyShapeStyle(Theme.text.opacity(0.12)), in: RoundedRectangle(cornerRadius: 10))
                    .overlay(RoundedRectangle(cornerRadius: 10).strokeBorder(Theme.text.opacity(selected ? 0 : 0.2)))
                }
                .buttonStyle(.plain)
                .help("Play the channel showing this game (right-click to choose)")
            }
        }
    }
}

// MARK: - Score bug

/// The highlighted game: score, period by period with the sport's key stat, that stat and the win
/// probability as bars, the latest scoring play, and Watch / Multiview / Stats.
struct ScoreBug: View {
    let game: SportsGame
    let box: BoxScore?
    var finding = false
    var inMulti = false
    var reminder = false
    var onWatch: (Bool) -> Void
    var onMulti: () -> Void
    var onRemind: () -> Void
    var onStats: () -> Void

    private var league: League? { League.byId[game.league] }
    private var awayColor: Color { teamColor(game.away, Color(red: 0.25, green: 0.45, blue: 0.88)) }
    private var homeColor: Color { teamColor(game.home, Color(red: 0.78, green: 0.25, blue: 0.3)) }

    /// The sport's key stat: (short column title, label shown on the bar, away, home).
    private var keyStat: (String, String, String, String)? {
        guard let stats = box?.stats, !stats.isEmpty else { return nil }
        let wanted: [(String, [String])]
        switch league?.sport {
        case "Hockey": wanted = [("SOG", ["shots on goal", "shots", "sog"])]
        case "Basketball": wanted = [("FG%", ["field goal %", "fg%", "field goal percentage"])]
        case "Football": wanted = [("YDS", ["total yards", "yards"])]
        case "Soccer": wanted = [("SOG", ["shots on target", "on target", "shots on goal", "sog"]), ("SH", ["shots"])]
        case "Baseball": wanted = [("H", ["hits"])]
        default: wanted = []
        }
        for (short, names) in wanted {
            for n in names {
                if let s = stats.first(where: { $0.0.lowercased() == n }) {
                    let label = s.0.count <= 3 ? s.0.uppercased() : s.0
                    return (short, label, s.1, s.2)
                }
            }
        }
        return nil
    }

    private var periods: [String] {
        if let p = box?.periods, !p.isEmpty { return p }
        let n = max(game.away.lines.count, game.home.lines.count)
        let sport = league?.sport
        let reg = sport == "Hockey" ? 3 : (sport == "Soccer" || game.league == "ncaab" ? 2 : (sport == "Baseball" ? 9 : 4))
        return (0..<n).map { $0 < reg || sport == "Baseball" ? "\($0 + 1)" : ($0 == reg ? "OT" : "OT\($0 - reg + 1)") }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 6) {
                Text([league?.name, venue].compactMap { $0 }.joined(separator: " · "))
                    .font(.system(size: 11.5, weight: .bold)).foregroundStyle(Theme.textDim).lineLimit(1)
                Spacer(minLength: 4)
                if game.state == .live {
                    HStack(spacing: 4) { Circle().fill(LiveDot.red).frame(width: 6, height: 6); Text("LIVE") }
                        .font(.system(size: 11, weight: .heavy)).foregroundStyle(LiveDot.red)
                }
            }
            HStack(alignment: .center, spacing: 6) {
                teamColumn(game.away)
                VStack(spacing: 4) {
                    if game.state == .pre {
                        Text(StatusBadgeText.pre(game)).font(.system(size: 26, weight: .heavy)).lineLimit(1).minimumScaleFactor(0.6)
                    } else {
                        HStack(spacing: 6) {
                            Text(game.away.score ?? "–").opacity(losing(game.away, game.home, game) ? 0.5 : 1)
                            Text("–").opacity(0.3)
                            Text(game.home.score ?? "–").opacity(losing(game.home, game.away, game) ? 0.5 : 1)
                        }
                        .font(.system(size: 46, weight: .heavy).monospacedDigit())
                        .lineLimit(1).minimumScaleFactor(0.5)
                    }
                    Text(game.state == .pre ? (game.networks.first ?? "") : game.detail.uppercased())
                        .font(.system(size: 11.5, weight: .bold))
                        .foregroundStyle(game.state == .live ? LiveDot.red : Theme.textDim).lineLimit(1)
                }
                .frame(maxWidth: .infinity)
                .layoutPriority(1)
                teamColumn(game.home)
            }
            if game.state != .pre && !periods.isEmpty { lineScore }
            if let k = keyStat { bar(k.2, k.1, k.3, StatNumber.parse(k.2), StatNumber.parse(k.3)) }
            if let w = box?.homeWin, game.state != .final {
                bar("\(Int(((1 - w) * 100).rounded()))%", game.state == .pre ? "Projected win chance" : "Win probability",
                    "\(Int((w * 100).rounded()))%", 1 - w, w)
            }
            if game.state == .live, let p = box?.plays.last {
                HStack(alignment: .top, spacing: 8) {
                    Text("LAST").font(.system(size: 10, weight: .heavy)).foregroundStyle(.yellow).padding(.top, 1)
                    Text(p).font(.system(size: 12)).lineLimit(2)
                }
                .padding(.horizontal, 11).padding(.vertical, 8)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Theme.text.opacity(0.07), in: RoundedRectangle(cornerRadius: 12))
            }
            buttons
        }
        .padding(18)
        .background(RoundedRectangle(cornerRadius: 26).fill(Theme.text.opacity(0.08)))
        .overlay(RoundedRectangle(cornerRadius: 26).strokeBorder(Theme.text.opacity(0.16)))
    }

    private var venue: String? {
        box?.info.first { $0.0 == "Venue" }.map { $0.1.components(separatedBy: ",").first ?? $0.1 }
    }

    private func teamColumn(_ t: SportsTeam) -> some View {
        VStack(spacing: 4) {
            SportsTeamLogo(team: t).frame(width: 52, height: 52)
            Text(t.name).font(.system(size: 13.5, weight: .bold)).lineLimit(1).minimumScaleFactor(0.75)
            if let r = t.record { Text(r).font(.system(size: 10.5)).foregroundStyle(Theme.textDim).lineLimit(1) }
        }
        .frame(minWidth: 70, maxWidth: 110)
    }

    private var lineScore: some View {
        let ps = periods
        let k = keyStat
        // Baseball's nine-plus innings get narrower columns.
        let colW: CGFloat = ps.count > 5 ? 20 : 28
        return Grid(alignment: .center, horizontalSpacing: 4, verticalSpacing: 5) {
            GridRow {
                Text("").frame(maxWidth: .infinity, alignment: .leading)
                ForEach(Array(ps.enumerated()), id: \.offset) { _, p in Text(p).frame(width: colW) }
                Text("T").frame(width: 30)
                if let k { Text(k.0).frame(width: 40) }
            }
            .font(.system(size: 10.5, weight: .bold)).foregroundStyle(Theme.textDim)
            row(game.away, ps.count, colW, k?.2)
            row(game.home, ps.count, colW, k?.3)
        }
        .padding(.horizontal, 12).padding(.vertical, 8)
        .background(Color.black.opacity(Palette.current.isLight ? 0.05 : 0.16), in: RoundedRectangle(cornerRadius: 14))
    }

    private func row(_ t: SportsTeam, _ n: Int, _ colW: CGFloat, _ extra: String?) -> some View {
        GridRow {
            Text(t.abbr).font(.system(size: 12.5, weight: .bold)).frame(maxWidth: .infinity, alignment: .leading)
            ForEach(0..<n, id: \.self) { i in
                Text(i < t.lines.count ? t.lines[i] : "–").frame(width: colW)
            }
            Text(t.score ?? "–").fontWeight(.heavy).frame(width: 30)
            if extra != nil || keyStat != nil { Text(extra ?? "").frame(width: 40) }
        }
        .font(.system(size: 12.5, weight: .semibold).monospacedDigit())
        .lineLimit(1).minimumScaleFactor(0.7)
    }

    private func bar(_ left: String, _ label: String, _ right: String, _ a: Double?, _ h: Double?) -> some View {
        VStack(spacing: 5) {
            HStack {
                Text(left).fontWeight(.bold)
                Spacer()
                Text(label).foregroundStyle(Theme.textDim)
                Spacer()
                Text(right).fontWeight(.bold)
            }
            .font(.system(size: 11.5).monospacedDigit()).lineLimit(1)
            if let a, let h, a + h > 0 {
                GeometryReader { geo in
                    HStack(spacing: 3) {
                        Capsule().fill(awayColor).frame(width: max(2, (geo.size.width - 3) * a / (a + h)))
                        Capsule().fill(homeColor.opacity(awayColor == homeColor ? 0.45 : 1))
                    }
                }
                .frame(height: 6)
            }
        }
    }

    private var buttons: some View {
        VStack(spacing: 8) {
            if game.state != .final {
                Button { onWatch(false) } label: {
                    HStack(spacing: 7) {
                        if finding { ProgressView().controlSize(.small) } else { Image(systemName: "play.fill") }
                        Text(finding ? "Finding the channel…" : "Watch" + (game.networks.first.map { " · \($0)" } ?? ""))
                            .lineLimit(1)
                    }
                    .font(.system(size: 13.5, weight: .bold)).foregroundStyle(Theme.background)
                    .frame(maxWidth: .infinity).frame(height: 38)
                    .background(Theme.text, in: RoundedRectangle(cornerRadius: 13))
                }
                .buttonStyle(.plain)
                .contextMenu { Button("Choose channel…") { onWatch(true) } }
                Text("Right-click Watch to choose a channel")
                    .font(.system(size: 10.5)).foregroundStyle(Theme.textDim)
                    .frame(maxWidth: .infinity).padding(.top, -3)
            }
            HStack(spacing: 8) {
                if game.state == .pre {
                    small(reminder ? "Reminder on" : "Remind me", reminder ? "bell.fill" : "bell", action: onRemind)
                } else if game.state == .live {
                    small(inMulti ? "In Multiview" : "Multiview", inMulti ? "rectangle.split.2x2.fill" : "rectangle.split.2x2", action: onMulti)
                }
                Button(action: onStats) {
                    Label("Stats", systemImage: "list.bullet.rectangle")
                        .font(.system(size: 12.5, weight: .bold)).foregroundStyle(Palette.current.isLight ? Color(red: 0.55, green: 0.38, blue: 0) : Color(red: 1, green: 0.89, blue: 0.6))
                        .frame(maxWidth: .infinity).frame(height: 34)
                        .background(Color(red: 1, green: 0.84, blue: 0.42).opacity(0.16), in: RoundedRectangle(cornerRadius: 12))
                        .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(Color(red: 1, green: 0.84, blue: 0.42).opacity(0.45)))
                }
                .buttonStyle(.plain)
            }
        }
    }

    private func small(_ title: String, _ icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: icon).font(.system(size: 12.5, weight: .bold)).lineLimit(1)
                .frame(maxWidth: .infinity).frame(height: 34)
                .glass(radius: 12)
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Shared bits

struct SportsTeamLogo: View {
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

// MARK: - Racing

/// Horse racing: the racing channels in the playlist with what's on now and next from the guide,
/// and the highlighted channel's coming races on the right. (No free feed has North American
/// racecards or results, so this is built from the channels.)
struct RacingView: View {
    @ObservedObject var live: LiveStore
    var bugWidth: CGFloat
    var onPlay: (Channel, [Channel]) -> Void
    @State private var channels: [Channel]?
    @State private var focusId: String?

    var body: some View {
        HStack(alignment: .top, spacing: 16) {
            Group {
                if let channels, !channels.isEmpty {
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: 6) {
                            Text("HORSE RACING · \(channels.count) CHANNELS")
                                .font(.system(size: 11, weight: .bold)).foregroundStyle(Theme.textDim).padding(.leading, 4)
                            ForEach(channels) { ch in row(ch) }
                        }
                        .padding(.bottom, 12)
                    }
                    .scrollIndicators(.never)
                } else if channels == nil {
                    ProgressView().controlSize(.small).frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    VStack(spacing: 6) {
                        Image(systemName: "figure.equestrian.sports").font(.system(size: 30)).foregroundStyle(Theme.textDim).padding(.bottom, 6)
                        Text("No horse racing channels found").font(.headline)
                        Text("Looks for TVG, FanDuel TV, Racing TV, Sky Sports Racing and Horse Racing groups.")
                            .font(.callout).foregroundStyle(Theme.textDim)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
            .frame(minWidth: 0, maxWidth: .infinity, maxHeight: .infinity)
            if let ch = focused {
                ScrollView { panel(ch).padding(.bottom, 12) }
                    .scrollIndicators(.never)
                    .frame(width: bugWidth)
            }
        }
        .frame(maxHeight: .infinity)
        .task(id: live.channels.count) {
            let list = await live.racingChannels()
            channels = list
            for ch in list { live.loadEPG(ch) }
        }
    }

    private var focused: Channel? { channels?.first { $0.id == focusId } ?? channels?.first }

    private func now(_ ch: Channel) -> Programme? { live.nowNext[ch.id]?.first { $0.start <= Date() && $0.end > Date() } ?? live.nowNext[ch.id]?.first }
    private func upcoming(_ ch: Channel) -> [Programme] { (live.nowNext[ch.id] ?? []).filter { $0.start > Date() } }

    private func play(_ ch: Channel) { focusId = ch.id; onPlay(ch, []) }

    private func row(_ ch: Channel) -> some View {
        let on = ch.id == focused?.id
        let p = now(ch)
        return HStack(spacing: 12) {
            RemoteImage(url: ch.logo, maxPixel: 80).frame(width: 44, height: 30)
            VStack(alignment: .leading, spacing: 3) {
                Text(ch.name).font(.system(size: 14, weight: .bold)).lineLimit(1)
                if let p {
                    Text(p.title).font(.system(size: 12)).foregroundStyle(Theme.textDim).lineLimit(1)
                    GeometryReader { g in
                        let f = max(0, min(1, Date().timeIntervalSince(p.start) / max(1, p.end.timeIntervalSince(p.start))))
                        ZStack(alignment: .leading) {
                            Capsule().fill(Theme.text.opacity(0.1))
                            Capsule().fill(Theme.text.opacity(0.6)).frame(width: g.size.width * f)
                        }
                    }
                    .frame(height: 3).frame(maxWidth: 220)
                } else {
                    Text("No guide information").font(.system(size: 12)).foregroundStyle(Theme.textDim)
                }
            }
            .frame(minWidth: 0, maxWidth: .infinity, alignment: .leading)
            if let p { Text("\(Fmt.time(p.start)) – \(Fmt.time(p.end))").font(.system(size: 11.5)).foregroundStyle(Theme.textDim).lineLimit(1) }
            Button { play(ch) } label: {
                HStack(spacing: 5) { Image(systemName: "play.fill").font(.system(size: 9)); Text("Watch") }
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(on ? Theme.background : Theme.text)
                    .frame(width: 92, height: 30)
                    .background(on ? AnyShapeStyle(Theme.text) : AnyShapeStyle(Theme.text.opacity(0.12)), in: RoundedRectangle(cornerRadius: 10))
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 14).padding(.vertical, 9)
        .glass(radius: 18, on: on)
        .contentShape(RoundedRectangle(cornerRadius: 18))
        .onTapGesture { focusId = ch.id }
    }

    private func panel(_ ch: Channel) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                RemoteImage(url: ch.logo, maxPixel: 120).frame(width: 64, height: 42)
                Text(ch.name).font(.system(size: 17, weight: .heavy)).lineLimit(2)
            }
            if let p = now(ch) {
                VStack(alignment: .leading, spacing: 4) {
                    Text("ON NOW").font(.system(size: 10.5, weight: .heavy)).foregroundStyle(LiveDot.red)
                    Text(p.title).font(.system(size: 15, weight: .bold))
                    Text("\(Fmt.time(p.start)) – \(Fmt.time(p.end))").font(.system(size: 11.5)).foregroundStyle(Theme.textDim)
                    if !p.description.isEmpty { Text(p.description).font(.system(size: 12)).foregroundStyle(Theme.textDim).lineLimit(5) }
                }
            }
            let next = upcoming(ch)
            if !next.isEmpty {
                VStack(alignment: .leading, spacing: 6) {
                    Text("COMING UP").font(.system(size: 10.5, weight: .heavy)).foregroundStyle(Theme.textDim)
                    ForEach(next) { p in
                        HStack(alignment: .firstTextBaseline, spacing: 8) {
                            Text(Fmt.time(p.start)).font(.system(size: 12, weight: .bold).monospacedDigit()).frame(width: 64, alignment: .leading)
                            Text(p.title).font(.system(size: 12.5)).lineLimit(2)
                        }
                    }
                }
            }
            Button { play(ch) } label: {
                HStack(spacing: 7) { Image(systemName: "play.fill"); Text("Watch") }
                    .font(.system(size: 13.5, weight: .bold)).foregroundStyle(Theme.background)
                    .frame(maxWidth: .infinity).frame(height: 38)
                    .background(Theme.text, in: RoundedRectangle(cornerRadius: 13))
            }
            .buttonStyle(.plain)
        }
        .padding(16)
        .glass(radius: 22)
    }
}
