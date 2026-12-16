import SwiftUI

/// One game: score by period, scoring plays and team stats (refreshed while it's on), stars to
/// make either team a favourite, and each team's next games with reminders.
struct GameDetailView: View {
    let game: SportsGame
    @ObservedObject var store: SportsStore
    /// true = choose the channel from a list.
    var onWatch: (Bool) -> Void
    var onClose: () -> Void

    @State private var box: BoxScore?
    @State private var boxFailed = false
    @State private var teamTab = 0
    @State private var playerTab = 0
    @State private var schedules: [String: [SportsGame]] = [:]

    /// The latest version of the game from the scoreboard (scores move while the sheet is open).
    private var g: SportsGame {
        store.games(game.league, day: 0).first { $0.id == game.id }
            ?? store.games(game.league).first { $0.id == game.id } ?? game
    }
    private var league: League? { League.byId[game.league] }

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack {
                Text(league?.name ?? "").font(.system(size: 11, weight: .heavy)).tracking(0.8).foregroundStyle(Theme.label)
                Spacer()
                StatusBadge(game: g)
                Button(action: onClose) { Image(systemName: "xmark.circle.fill").font(.title3) }
                    .buttonStyle(.plain).foregroundStyle(Theme.textDim).keyboardShortcut(.cancelAction)
            }
            HStack(spacing: 18) {
                teamColumn(g.away)
                VStack(spacing: 4) {
                    if g.state != .pre {
                        Text("\(g.away.score ?? "–")  –  \(g.home.score ?? "–")").font(.system(size: 34, weight: .heavy).monospacedDigit())
                    } else {
                        Text(Fmt.time(g.start)).font(.system(size: 26, weight: .heavy))
                    }
                    Text(g.networks.joined(separator: ", ")).font(.caption).foregroundStyle(Theme.textDim).lineLimit(1)
                }
                .frame(maxWidth: .infinity)
                teamColumn(g.home)
            }
            if g.state != .final {
                HStack(spacing: 10) {
                    Button { onWatch(false) } label: {
                        Label("Watch", systemImage: "play.fill").font(.system(size: 13, weight: .bold)).foregroundStyle(.white)
                            .padding(.horizontal, 16).padding(.vertical, 8)
                            .background(Theme.gradient, in: RoundedRectangle(cornerRadius: 10))
                    }
                    .buttonStyle(.plain)
                    Button("Choose channel…") { onWatch(true) }
                    Button(store.multi.contains { $0.id == g.id } ? "Remove from Multiview" : "Add to Multiview") {
                        if let i = store.multi.firstIndex(where: { $0.id == g.id }) { store.multi.remove(at: i) }
                        else if store.multi.count < MultiViewModel.maxTiles { store.multi.append(g) }
                    }
                    if g.state == .pre {
                        Button { store.toggleReminder(g) } label: {
                            Label(store.hasReminder(g) ? "Reminder on" : "Remind me", systemImage: store.hasReminder(g) ? "bell.fill" : "bell")
                        }
                    }
                }
            }
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    boxScore
                    winChance
                    teamStats
                    leadersCard
                    playerStats
                    infoCard
                    teamSchedules
                }
            }
            .scrollIndicators(.never)
        }
        .padding(24)
        // Sized by whoever shows it (Sports fits it to the window).
        .frame(minWidth: 320, maxWidth: .infinity, minHeight: 320, maxHeight: .infinity)
        .background(GlowBackground())
        .task(id: g.state) {
            // Box score now, and again every 30 s while the game is on.
            repeat {
                if let b = try? await ESPN.summary(g) { box = b; boxFailed = false } else if box == nil { boxFailed = true }
                if g.state != .live { break }
                try? await Task.sleep(for: .seconds(30))
            } while !Task.isCancelled
        }
    }

    private func teamColumn(_ t: SportsTeam) -> some View {
        VStack(spacing: 6) {
            TeamLogoBig(team: t).frame(width: 56, height: 56)
            Text(t.name).font(.system(size: 15, weight: .bold)).lineLimit(1)
            if let r = t.record { Text(r).font(.caption).foregroundStyle(Theme.textDim) }
            Button { store.toggleFavorite(t, league: g.league) } label: {
                Image(systemName: store.isFavorite(t, league: g.league) ? "star.fill" : "star")
                    .foregroundStyle(store.isFavorite(t, league: g.league) ? Color.yellow : Theme.textDim)
            }
            .buttonStyle(.plain)
            .help(store.isFavorite(t, league: g.league) ? "Remove from My teams" : "Add to My teams")
        }
        .frame(width: 150)
    }

    @ViewBuilder private var boxScore: some View {
        if g.state != .pre {
            SettingsCard(title: "Box score") {
                VStack(alignment: .leading, spacing: 10) {
                    let periods = box?.periods ?? []
                    if !periods.isEmpty {
                        Grid(alignment: .trailing, horizontalSpacing: 14, verticalSpacing: 6) {
                            GridRow {
                                Text("").frame(width: 60, alignment: .leading)
                                ForEach(periods, id: \.self) { Text($0).foregroundStyle(Theme.textDim) }
                                Text("T").bold()
                            }
                            lineRow(g.away, periods.count)
                            lineRow(g.home, periods.count)
                        }
                        .font(.system(size: 12.5).monospacedDigit())
                    }
                    if let box, !box.plays.isEmpty {
                        Divider().overlay(Theme.stroke)
                        ForEach(Array(box.plays.enumerated()), id: \.offset) { _, p in
                            Text(p).font(.system(size: 12)).foregroundStyle(Theme.text.opacity(0.85))
                        }
                    }
                    if box == nil && !boxFailed { ProgressView().controlSize(.small) }
                    if boxFailed || (league?.tsdb.isEmpty == false) {
                        Text("No box score for this game.").font(.caption).foregroundStyle(Theme.textDim)
                    }
                }
                .padding(14)
            }
        }
    }

    /// Win chance bar (live for NFL/NBA/college, the pre-game projection otherwise).
    @ViewBuilder private var winChance: some View {
        if let w = box?.homeWin, g.state != .final {
            SettingsCard(title: g.state == .pre ? "Projected win chance" : "Win probability") {
                VStack(spacing: 6) {
                    HStack {
                        Text("\(g.away.abbr) \(Int(((1 - w) * 100).rounded()))%").bold()
                        Spacer()
                        Text("\(Int((w * 100).rounded()))% \(g.home.abbr)").bold()
                    }
                    .font(.system(size: 12.5).monospacedDigit())
                    CompareBar(away: 1 - w, home: w, awayColor: teamColor(g.away), homeColor: teamColor(g.home)).frame(height: 8)
                }
                .padding(14)
            }
        }
    }

    /// Every team stat the feed has, side by side with a bar showing who's ahead.
    @ViewBuilder private var teamStats: some View {
        if let box, !box.stats.isEmpty {
            SettingsCard(title: "Team stats") {
                VStack(spacing: 9) {
                    HStack {
                        Text(g.away.abbr).bold(); Spacer(); Text(g.home.abbr).bold()
                    }
                    .font(.system(size: 12))
                    ForEach(Array(box.stats.enumerated()), id: \.offset) { _, s in
                        VStack(spacing: 3) {
                            HStack {
                                Text(s.1).frame(width: 90, alignment: .leading)
                                Text(s.0).foregroundStyle(Theme.textDim).frame(maxWidth: .infinity)
                                Text(s.2).frame(width: 90, alignment: .trailing)
                            }
                            .font(.system(size: 12).monospacedDigit())
                            if let a = StatNumber.parse(s.1), let h = StatNumber.parse(s.2), a + h > 0 {
                                CompareBar(away: a / (a + h), home: h / (a + h),
                                           awayColor: teamColor(g.away), homeColor: teamColor(g.home)).frame(height: 4)
                            }
                        }
                    }
                }
                .padding(14)
            }
        }
    }

    @ViewBuilder private var leadersCard: some View {
        if let box, !box.leaders.isEmpty {
            SettingsCard(title: g.state == .pre ? "Season leaders" : "Game leaders") {
                Grid(alignment: .leading, horizontalSpacing: 14, verticalSpacing: 7) {
                    GridRow {
                        Text("").gridColumnAlignment(.leading)
                        Text(g.away.abbr).bold(); Text(g.home.abbr).bold()
                    }
                    ForEach(Array(box.leaders.enumerated()), id: \.offset) { _, l in
                        GridRow {
                            Text(l.0).foregroundStyle(Theme.textDim)
                            Text(l.1).lineLimit(1)
                            Text(l.2).lineLimit(1)
                        }
                    }
                }
                .font(.system(size: 12))
                .padding(14)
            }
        }
    }

    /// Each player's line, one team at a time.
    @ViewBuilder private var playerStats: some View {
        if let box, !box.players.isEmpty {
            let teams = [g.away, g.home].filter { t in box.players.contains { $0.team == t.abbr } }
            let pick = teams[min(playerTab, teams.count - 1)]
            SettingsCard(title: "Player stats") {
                VStack(alignment: .leading, spacing: 12) {
                    if teams.count > 1 {
                        Picker("", selection: $playerTab) {
                            ForEach(Array(teams.enumerated()), id: \.offset) { i, t in Text(t.name).tag(i) }
                        }
                        .pickerStyle(.segmented).labelsHidden()
                    }
                    ForEach(Array(box.players.filter { $0.team == pick.abbr }.enumerated()), id: \.offset) { _, table in
                        VStack(alignment: .leading, spacing: 6) {
                            Text(table.title).font(.system(size: 11, weight: .heavy)).tracking(0.6).foregroundStyle(Theme.label)
                            ScrollView(.horizontal) {
                                Grid(alignment: .trailing, horizontalSpacing: 12, verticalSpacing: 5) {
                                    GridRow {
                                        Text("Player").gridColumnAlignment(.leading)
                                        ForEach(Array(table.labels.enumerated()), id: \.offset) { _, l in Text(l) }
                                    }
                                    .foregroundStyle(Theme.textDim)
                                    ForEach(Array(table.rows.enumerated()), id: \.offset) { _, r in
                                        GridRow {
                                            HStack(spacing: 5) {
                                                Text(r.name).lineLimit(1)
                                                if !r.pos.isEmpty { Text(r.pos).font(.system(size: 10)).foregroundStyle(Theme.textDim) }
                                            }
                                            ForEach(table.labels.indices, id: \.self) { i in Text(i < r.values.count ? r.values[i] : "") }
                                        }
                                    }
                                    if table.totals.contains(where: { !$0.isEmpty }) {
                                        GridRow {
                                            Text("Team").bold()
                                            ForEach(table.labels.indices, id: \.self) { i in Text(i < table.totals.count ? table.totals[i] : "").bold() }
                                        }
                                    }
                                }
                                .font(.system(size: 11.5).monospacedDigit())
                                .padding(.bottom, 4)
                            }
                            .scrollIndicators(.automatic)
                        }
                    }
                }
                .padding(14)
            }
        }
    }

    @ViewBuilder private var infoCard: some View {
        if let box, !box.info.isEmpty {
            SettingsCard(title: "Game info") {
                Grid(alignment: .leading, horizontalSpacing: 14, verticalSpacing: 6) {
                    ForEach(Array(box.info.enumerated()), id: \.offset) { _, i in
                        GridRow { Text(i.0).foregroundStyle(Theme.textDim); Text(i.1) }
                    }
                }
                .font(.system(size: 12))
                .padding(14)
            }
        }
    }

    private func teamColor(_ t: SportsTeam) -> Color { t.color.map { Color(hex: $0) } ?? Theme.accent }

    private func lineRow(_ t: SportsTeam, _ n: Int) -> some View {
        GridRow {
            Text(t.abbr).bold().frame(width: 60, alignment: .leading)
            ForEach(0..<n, id: \.self) { i in Text(i < t.lines.count ? t.lines[i] : "–") }
            Text(t.score ?? "–").bold()
        }
    }

    private var teamSchedules: some View {
        let teams = [g.away, g.home]
        let t = teams[teamTab]
        return SettingsCard(title: "Next games") {
            VStack(alignment: .leading, spacing: 8) {
                Picker("", selection: $teamTab) {
                    Text(g.away.name).tag(0); Text(g.home.name).tag(1)
                }
                .pickerStyle(.segmented).labelsHidden()
                if let list = schedules[t.id] {
                    if list.isEmpty { Text("No upcoming games found.").font(.caption).foregroundStyle(Theme.textDim) }
                    ForEach(list) { n in
                        HStack {
                            Text(n.start.formatted(.dateTime.weekday(.abbreviated).month(.abbreviated).day()))
                                .frame(width: 90, alignment: .leading).foregroundStyle(Theme.textDim)
                            Text(Fmt.time(n.start)).frame(width: 70, alignment: .leading).foregroundStyle(Theme.textDim)
                            Text(n.away.id == t.id ? "at \(n.home.name)" : "vs \(n.away.name)").lineLimit(1)
                            Spacer()
                            Button { store.toggleReminder(n) } label: {
                                Image(systemName: store.hasReminder(n) ? "bell.fill" : "bell")
                                    .foregroundStyle(store.hasReminder(n) ? Theme.accent : Theme.textDim)
                            }
                            .buttonStyle(.plain)
                            .help("Remind me 5 minutes before it starts")
                        }
                        .font(.system(size: 12.5))
                    }
                } else {
                    ProgressView().controlSize(.small)
                }
            }
            .padding(14)
        }
        .task(id: t.id) {
            guard schedules[t.id] == nil, let league else { return }
            schedules[t.id] = (try? await ESPN.teamSchedule(league, team: t.id)) ?? []
        }
    }
}

/// Two-colour bar: the away share from the left, the home share from the right.
private struct CompareBar: View {
    let away: Double
    let home: Double
    let awayColor: Color
    let homeColor: Color
    var body: some View {
        GeometryReader { geo in
            HStack(spacing: 2) {
                Capsule().fill(awayColor).frame(width: max(0, (geo.size.width - 2) * away))
                Capsule().fill(homeColor.opacity(awayColor == homeColor ? 0.45 : 1))
            }
        }
        .background(Capsule().fill(Theme.surfaceHigh))
    }
}

/// A stat value as a number for the comparison bar: "34", "52.3%", "32:10" (minutes:seconds).
/// Values like "3-10" or "1/4" aren't compared.
enum StatNumber {
    static func parse(_ s: String) -> Double? {
        let v = s.trimmingCharacters(in: .whitespaces).replacingOccurrences(of: "%", with: "")
        if v.contains(":") {
            let p = v.split(separator: ":").compactMap { Double($0) }
            return p.count == 2 ? p[0] * 60 + p[1] : nil
        }
        guard let d = Double(v), d >= 0 else { return nil }
        return d
    }
}

private struct TeamLogoBig: View {
    let team: SportsTeam
    var body: some View {
        ZStack {
            Circle().fill(team.color.map { Color(hex: $0) } ?? Theme.surfaceHigh)
            Text(team.abbr).font(.system(size: 14, weight: .heavy)).foregroundStyle(.white)
            if let logo = team.logo {
                Circle().fill(Color.white.opacity(0.92))
                RemoteImage(url: logo, maxPixel: 140).padding(7)
            }
        }
        .clipShape(Circle())
        .overlay(Circle().stroke(Theme.stroke))
    }
}

/// League table.
struct StandingsView: View {
    let league: League
    @ObservedObject var store: SportsStore
    var onClose: () -> Void
    @State private var groups: [StandingsGroup]?

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Text("\(league.name) standings").font(.system(size: 22, weight: .heavy))
                Spacer()
                Button(action: onClose) { Image(systemName: "xmark.circle.fill").font(.title3) }
                    .buttonStyle(.plain).foregroundStyle(Theme.textDim).keyboardShortcut(.cancelAction)
            }
            if let groups {
                if groups.isEmpty {
                    Text(league.tsdb.isEmpty ? "Standings aren't available right now." : "Standings aren't available for \(league.name).")
                        .foregroundStyle(Theme.textDim).frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 18) {
                            ForEach(groups) { gr in
                                SettingsCard(title: gr.name) {
                                    Grid(alignment: .trailing, horizontalSpacing: 14, verticalSpacing: 6) {
                                        GridRow {
                                            Text("#").foregroundStyle(Theme.textDim)
                                            Text("Team").gridColumnAlignment(.leading).foregroundStyle(Theme.textDim)
                                            ForEach(gr.columns, id: \.self) { Text($0).foregroundStyle(Theme.textDim) }
                                        }
                                        ForEach(Array(gr.rows.enumerated()), id: \.offset) { i, r in
                                            GridRow {
                                                Text("\(i + 1)").foregroundStyle(Theme.textDim)
                                                HStack(spacing: 8) {
                                                    if let l = r.logo { RemoteImage(url: l, maxPixel: 48).frame(width: 18, height: 18) }
                                                    Text(r.name).lineLimit(1)
                                                    if store.favorites.contains("\(league.id):\(r.id)") {
                                                        Image(systemName: "star.fill").font(.system(size: 9)).foregroundStyle(.yellow)
                                                    }
                                                }
                                                .gridColumnAlignment(.leading)
                                                ForEach(Array(r.values.enumerated()), id: \.offset) { _, v in Text(v) }
                                            }
                                        }
                                    }
                                    .font(.system(size: 12.5).monospacedDigit())
                                    .padding(14)
                                }
                            }
                        }
                    }
                    .scrollIndicators(.never)
                }
            } else {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .padding(24)
        .frame(width: 600, height: 640)
        .background(GlowBackground())
        .task { groups = (try? await ESPN.standings(league)) ?? [] }
    }
}

/// Heads-up at the top of the window in any tab: kick-off, close game or reminder.
struct SportsAlertBanner: View {
    let alert: SportsAlert
    var onWatch: () -> Void
    var onDismiss: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: "sportscourt.fill").font(.system(size: 18)).foregroundStyle(Theme.accent)
            VStack(alignment: .leading, spacing: 2) {
                Text(alert.title).font(.system(size: 13.5, weight: .bold)).lineLimit(1)
                Text(alert.message).font(.system(size: 12)).foregroundStyle(Theme.textDim).lineLimit(1)
            }
            Spacer(minLength: 10)
            Button(action: onWatch) {
                Label("Watch", systemImage: "play.fill").font(.system(size: 12.5, weight: .bold)).foregroundStyle(.white)
                    .padding(.horizontal, 12).padding(.vertical, 6)
                    .background(Theme.gradient, in: RoundedRectangle(cornerRadius: 9))
            }
            .buttonStyle(.plain)
            Button(action: onDismiss) { Image(systemName: "xmark") }.buttonStyle(.plain).foregroundStyle(Theme.textDim)
        }
        .padding(.horizontal, 16).padding(.vertical, 10)
        .frame(maxWidth: 560)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(Theme.violet.opacity(0.5)))
        .shadow(color: .black.opacity(0.4), radius: 14, y: 6)
        .padding(.top, 14)
        .task(id: alert.id) {
            try? await Task.sleep(for: .seconds(25))
            if !Task.isCancelled { onDismiss() }
        }
    }
}
