import Foundation

/// A league in the Sports section. Scores come from ESPN's free public scoreboard feed (no key).
struct League: Identifiable, Hashable {
    let id: String
    let name: String
    /// Short tag for the ticker and game cards.
    let short: String
    let sport: String
    /// ESPN path: sport/league.
    let path: String
    let icon: String
    /// TheSportsDB league id, for leagues ESPN doesn't cover (OHL, QMJHL). Empty = ESPN.
    var tsdb: String = ""

    /// Words that identify this league's package groups in a playlist ("NHL Center Ice", "NBA League Pass").
    var packageKeys: [String] {
        switch id {
        case "ncaab", "ncaaf", "ncaah": return ["ncaa", "college"]
        case "epl": return ["premierleague", "epl"]
        case "ucl": return ["championsleague", "ucl"]
        case "uel": return ["europaleague", "uel"]
        case "laliga": return ["laliga"]
        case "seriea": return ["seriea"]
        case "bundesliga": return ["bundesliga"]
        case "ligue1": return ["ligue1"]
        case "qmjhl": return ["qmjhl", "lhjmq"]
        default: return [id]
        }
    }

    static let all: [League] = [
        League(id: "nba", name: "NBA", short: "NBA", sport: "Basketball", path: "basketball/nba", icon: "basketball.fill"),
        League(id: "nhl", name: "NHL", short: "NHL", sport: "Hockey", path: "hockey/nhl", icon: "hockey.puck.fill"),
        League(id: "nfl", name: "NFL", short: "NFL", sport: "Football", path: "football/nfl", icon: "football.fill"),
        League(id: "mlb", name: "MLB", short: "MLB", sport: "Baseball", path: "baseball/mlb", icon: "baseball.fill"),
        League(id: "ohl", name: "OHL", short: "OHL", sport: "Hockey", path: "", icon: "hockey.puck.fill", tsdb: "5159"),
        League(id: "qmjhl", name: "QMJHL", short: "QMJHL", sport: "Hockey", path: "", icon: "hockey.puck.fill", tsdb: "5161"),
        League(id: "ncaab", name: "College Basketball", short: "NCAAB", sport: "Basketball", path: "basketball/mens-college-basketball", icon: "basketball.fill"),
        League(id: "ncaaf", name: "College Football", short: "NCAAF", sport: "Football", path: "football/college-football", icon: "football.fill"),
        League(id: "ncaah", name: "College Hockey", short: "NCAAH", sport: "Hockey", path: "hockey/mens-college-hockey", icon: "hockey.puck.fill"),
        League(id: "wnba", name: "WNBA", short: "WNBA", sport: "Basketball", path: "basketball/wnba", icon: "basketball.fill"),
        League(id: "mls", name: "MLS", short: "MLS", sport: "Soccer", path: "soccer/usa.1", icon: "soccerball"),
        League(id: "epl", name: "Premier League", short: "EPL", sport: "Soccer", path: "soccer/eng.1", icon: "soccerball"),
        League(id: "ucl", name: "Champions League", short: "UCL", sport: "Soccer", path: "soccer/uefa.champions", icon: "soccerball"),
        League(id: "uel", name: "Europa League", short: "UEL", sport: "Soccer", path: "soccer/uefa.europa", icon: "soccerball"),
        League(id: "laliga", name: "La Liga", short: "LIGA", sport: "Soccer", path: "soccer/esp.1", icon: "soccerball"),
        League(id: "seriea", name: "Serie A", short: "SERIE A", sport: "Soccer", path: "soccer/ita.1", icon: "soccerball"),
        League(id: "bundesliga", name: "Bundesliga", short: "BUND", sport: "Soccer", path: "soccer/ger.1", icon: "soccerball"),
        League(id: "ligue1", name: "Ligue 1", short: "L1", sport: "Soccer", path: "soccer/fra.1", icon: "soccerball"),
    ]

    static let byId: [String: League] = Dictionary(uniqueKeysWithValues: all.map { ($0.id, $0) })

    /// Standings columns to show (ESPN stat names), per sport.
    var standingsStats: [String] {
        switch sport {
        case "Hockey": return ["gamesPlayed", "wins", "losses", "otLosses", "points"]
        case "Basketball": return ["wins", "losses", "winPercent", "gamesBehind"]
        case "Football": return ["wins", "losses", "ties", "winPercent"]
        case "Baseball": return ["wins", "losses", "winPercent", "gamesBehind"]
        default: return ["gamesPlayed", "wins", "ties", "losses", "points"]
        }
    }
}

struct SportsTeam: Hashable, Codable {
    var id: String = ""
    var abbr: String
    var name: String
    var record: String?
    var score: String?
    var logo: String?
    var color: String?
    /// Names to look for in channel names and guide titles ("Celtics", "Boston Celtics", "Blue Devils").
    var keywords: [String] = []
    /// Score per period / quarter / half / inning.
    var lines: [String] = []
}

struct SportsGame: Identifiable, Hashable, Codable {
    enum State: Int, Codable { case live = 0, pre = 1, final = 2 }
    let id: String
    let league: String
    let start: Date
    let state: State
    /// ESPN's short status, e.g. "4:12 - 3rd", "Halftime", "Final/OT".
    let detail: String
    let away: SportsTeam
    let home: SportsTeam
    let networks: [String]
    var period: Int = 0
    /// Seconds left in the period (elapsed seconds for soccer).
    var clock: Double = 0

    var title: String { "\(away.name) at \(home.name)" }

    /// Live first, then upcoming by start time, then finished.
    static func order(_ a: SportsGame, _ b: SportsGame) -> Bool {
        if a.state != b.state { return a.state.rawValue < b.state.rawValue }
        return a.start < b.start
    }

    /// A tight finish worth an alert: one goal late in hockey or soccer, a few points late in
    /// basketball or football, one run from the 8th inning in baseball.
    var isClose: Bool {
        guard state == .live, let a = Double(away.score ?? ""), let h = Double(home.score ?? "") else { return false }
        let diff = abs(a - h)
        switch League.byId[league]?.sport {
        case "Hockey": return diff <= 1 && (period > 3 || (period == 3 && clock <= 300))
        case "Basketball":
            let last = league == "ncaab" ? 2 : 4
            return diff <= 5 && (period > last || (period == last && clock <= 300))
        case "Football": return diff <= 8 && (period > 4 || (period == 4 && clock <= 300))
        case "Baseball": return diff <= 1 && period >= 8
        case "Soccer": return diff <= 1 && period >= 2 && clock >= 75 * 60
        default: return false
        }
    }
}

struct BoxScore {
    /// Period labels ("1", "2", "3", "OT").
    var periods: [String] = []
    /// Team stat rows: label, away, home.
    var stats: [(String, String, String)] = []
    /// Goals, touchdowns, runs: "2nd 11:03 · TOR · Matthews (12) …".
    var plays: [String] = []
    /// Game (or season, before kick-off) leaders: category, away, home ("A. Matthews · 2 G").
    var leaders: [(String, String, String)] = []
    /// Player stat tables, away team's first.
    var players: [PlayerTable] = []
    /// Venue, attendance, officials, season series, win chance.
    var info: [(String, String)] = []
    /// Home team's win chance, 0...1, when the feed has one.
    var homeWin: Double?

    var isEmpty: Bool { stats.isEmpty && plays.isEmpty && leaders.isEmpty && players.isEmpty && info.isEmpty }
}

/// One player stat table ("Skaters", "Goalies", "Passing" …) for one team.
struct PlayerTable: Identifiable {
    struct Row { let name: String; let pos: String; let values: [String] }
    var id: String { team + ":" + title }
    let team: String
    let title: String
    let labels: [String]
    let rows: [Row]
    let totals: [String]
}

struct StandingsGroup: Identifiable {
    struct Row: Identifiable { let id: String; let abbr: String; let name: String; let logo: String?; let values: [String] }
    let id: String
    let name: String
    let columns: [String]
    let rows: [Row]
}

enum ESPN {
    struct HTTPError: LocalizedError {
        let code: Int
        var errorDescription: String? { "The score service answered HTTP \(code)." }
    }

    private static let session: URLSession = {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.requestCachePolicy = .reloadIgnoringLocalCacheData
        cfg.timeoutIntervalForRequest = 12
        cfg.httpMaximumConnectionsPerHost = 4
        return URLSession(configuration: cfg)
    }()

    fileprivate static func json(_ url: String, _ query: [String: String] = [:]) async throws -> [String: Any] {
        var c = URLComponents(string: url)!
        if !query.isEmpty { c.queryItems = query.map { URLQueryItem(name: $0.key, value: $0.value) } }
        let (data, resp) = try await session.data(from: c.url!)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard code == 200 else { throw HTTPError(code: code) }
        return try await Task.detached(priority: .utility) {
            (try JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
        }.value
    }

    /// ESPN serves the same feed from two addresses, and sometimes blocks a connection on only one of them.
    private static let hosts = ["https://site.api.espn.com", "https://site.web.api.espn.com"]
    /// The address that answered last; it is asked first.
    @MainActor private static var host = 0

    /// Reads `path` from the address that last worked, or from the other one if that fails.
    private static func get(_ path: String, _ query: [String: String] = [:]) async throws -> [String: Any] {
        let first = await host
        do { return try await json(hosts[first] + path, query) } catch {
            try Task.checkCancellation()
            let other = (first + 1) % hosts.count
            let root = try await json(hosts[other] + path, query)
            await MainActor.run { host = other }
            return root
        }
    }

    private static func base(_ league: League) -> String { "/apis/site/v2/sports/\(league.path)" }

    /// Games of one league on one day (yyyyMMdd), plus the league's logo when the feed has it.
    static func scoreboard(_ league: League, day: String) async throws -> (games: [SportsGame], logo: String?) {
        if !league.tsdb.isEmpty {
            return (try await SportsDB.day(league, day: day), await SportsDB.badge(league))
        }
        let root = try await get(base(league) + "/scoreboard", ["dates": day, "limit": "200"])
        // The logo made for dark backgrounds when there is one.
        let logos = ((root["leagues"] as? [[String: Any]])?.first?["logos"] as? [[String: Any]]) ?? []
        let dark = logos.first { (($0["rel"] as? [String]) ?? []).contains("dark") }
        return (parse(root, league: league.id), (dark ?? logos.first)?["href"] as? String)
    }

    /// A team's coming games (next five).
    static func teamSchedule(_ league: League, team: String) async throws -> [SportsGame] {
        if !league.tsdb.isEmpty { return try await SportsDB.next(league, team: team) }
        let root = try await get(base(league) + "/teams/\(team)/schedule")
        let now = Date().addingTimeInterval(-3 * 3600)
        return Array(parse(root, league: league.id).filter { $0.start > now && $0.state != .final }
            .sorted { $0.start < $1.start }.prefix(5))
    }

    /// Period scores, team stats and scoring plays for one game.
    static func summary(_ game: SportsGame) async throws -> BoxScore {
        guard let league = League.byId[game.league], league.tsdb.isEmpty else { return BoxScore() }
        let root = try await get(base(league) + "/summary", ["event": game.id])
        var box = BoxScore()
        let n = max(game.away.lines.count, game.home.lines.count)
        let reg = league.sport == "Hockey" ? 3 : (league.sport == "Soccer" || league.id == "ncaab" ? 2 : (league.sport == "Baseball" ? 9 : 4))
        box.periods = (0..<n).map { $0 < reg ? "\($0 + 1)" : (league.sport == "Baseball" ? "\($0 + 1)" : ($0 == reg ? "OT" : "OT\($0 - reg + 1)")) }
        // Team stats: the same labels for both teams, in the away / home order.
        let teams = ((root["boxscore"] as? [String: Any])?["teams"] as? [[String: Any]]) ?? []
        func stats(_ abbr: String) -> [(String, String)] {
            let t = teams.first { ((($0["team"] as? [String: Any])?["abbreviation"] as? String) ?? "") == abbr }
            return ((t?["statistics"] as? [[String: Any]]) ?? []).compactMap { s in
                guard let label = s["label"] as? String ?? s["name"] as? String, let v = s["displayValue"] as? String else { return nil }
                return (label, v)
            }
        }
        let a = stats(game.away.abbr), h = Dictionary(stats(game.home.abbr), uniquingKeysWith: { x, _ in x })
        box.stats = a.compactMap { (label, v) in h[label].map { (label, v, $0) } }
        // Scoring plays (soccer lists key events instead).
        var plays = (root["scoringPlays"] as? [[String: Any]]) ?? []
        if plays.isEmpty { plays = ((root["keyEvents"] as? [[String: Any]]) ?? []).filter { ($0["scoringPlay"] as? Bool) == true } }
        box.plays = plays.map { p in
            let period = ((p["period"] as? [String: Any])?["number"] as? Int).map { "P\($0)" } ?? ""
            let clock = (p["clock"] as? [String: Any])?["displayValue"] as? String ?? ""
            let team = ((p["team"] as? [String: Any])?["abbreviation"] as? String) ?? ""
            let text = p["text"] as? String ?? ""
            return [period, clock, team, text].filter { !$0.isEmpty }.joined(separator: " · ")
        }
        box.leaders = leaders(root, away: game.away.abbr, home: game.home.abbr)
        box.players = playerTables(root, order: [game.away.abbr, game.home.abbr], hockey: league.sport == "Hockey")
        (box.info, box.homeWin) = gameInfo(root, home: game.home.abbr)
        return box
    }

    private static func abbr(_ o: Any?) -> String { ((o as? [String: Any])?["abbreviation"] as? String) ?? "" }
    private static func text(_ v: Any?) -> String? {
        if let s = v as? String { return s }
        if let n = v as? NSNumber { return n.stringValue }
        return nil
    }

    /// Top player per category for each team ("Goals", "Passing yards" …).
    private static func leaders(_ root: [String: Any], away: String, home: String) -> [(String, String, String)] {
        let groups = (root["leaders"] as? [[String: Any]]) ?? []
        func cats(_ team: String) -> [(String, String)] {
            guard let g = groups.first(where: { abbr($0["team"]) == team }) else { return [] }
            return ((g["leaders"] as? [[String: Any]]) ?? []).compactMap { c in
                guard let label = c["displayName"] as? String ?? c["name"] as? String,
                      let top = (c["leaders"] as? [[String: Any]])?.first else { return nil }
                let a = top["athlete"] as? [String: Any]
                let who = a?["shortName"] as? String ?? a?["displayName"] as? String ?? ""
                let v = text(top["displayValue"]) ?? ""
                return who.isEmpty && v.isEmpty ? nil : (label, [who, v].filter { !$0.isEmpty }.joined(separator: " · "))
            }
        }
        let a = cats(away), h = Dictionary(cats(home), uniquingKeysWith: { x, _ in x })
        var out = a.map { ($0.0, $0.1, h[$0.0] ?? "–") }
        for (label, v) in cats(home) where !a.contains(where: { $0.0 == label }) { out.append((label, "–", v)) }
        return out
    }

    /// Per-player box score tables, grouped as the feed groups them (skaters / goalies, passing / rushing …).
    /// Hockey tables have 20+ columns in an odd order (blocks first, goals tenth): keep the useful
    /// ones, most important first.
    private static let skaterCols = ["G", "A", "+/-", "S", "TOI", "SHFT", "HT", "BS", "TK", "GV", "FO%", "PIM", "PPTOI", "SHTOI"]
    private static let goalieCols = ["SA", "GA", "SV", "SV%", "TOI", "PIM", "ESSV", "PPSV", "SHSV"]
    private static let groupNames = ["forwards": "Forwards", "defenses": "Defence", "goalies": "Goalies", "skaters": "Skaters"]

    private static func reorder(_ t: PlayerTable, cols: [String]) -> PlayerTable {
        let idx = cols.compactMap { t.labels.firstIndex(of: $0) }
        guard !idx.isEmpty else { return t }
        func pick(_ v: [String]) -> [String] { idx.map { $0 < v.count ? v[$0] : "" } }
        return PlayerTable(team: t.team, title: t.title, labels: idx.map { t.labels[$0] },
                           rows: t.rows.map { .init(name: $0.name, pos: $0.pos, values: pick($0.values)) },
                           totals: t.totals.isEmpty ? [] : pick(t.totals))
    }

    private static func playerTables(_ root: [String: Any], order: [String], hockey: Bool) -> [PlayerTable] {
        let teams = ((root["boxscore"] as? [String: Any])?["players"] as? [[String: Any]]) ?? []
        var out: [PlayerTable] = []
        for team in order {
            guard let t = teams.first(where: { abbr($0["team"]) == team }) else { continue }
            for s in (t["statistics"] as? [[String: Any]]) ?? [] {
                let labels = ((s["labels"] as? [Any]) ?? []).compactMap { text($0) }
                guard !labels.isEmpty else { continue }
                let rows: [PlayerTable.Row] = ((s["athletes"] as? [[String: Any]]) ?? []).compactMap { e in
                    if (e["didNotPlay"] as? Bool) == true { return nil }
                    let vals = ((e["stats"] as? [Any]) ?? []).compactMap { text($0) }
                    guard !vals.isEmpty else { return nil }
                    let a = e["athlete"] as? [String: Any] ?? [:]
                    let name = a["shortName"] as? String ?? a["displayName"] as? String ?? ""
                    let pos = ((a["position"] as? [String: Any])?["abbreviation"] as? String) ?? ""
                    return .init(name: name, pos: pos, values: vals)
                }
                guard !rows.isEmpty else { continue }
                let raw = s["text"] as? String ?? s["name"] as? String ?? s["type"] as? String ?? ""
                let title = groupNames[raw] ?? (raw.isEmpty ? "Players" : raw.prefix(1).uppercased() + raw.dropFirst())
                var table = PlayerTable(team: team, title: title, labels: labels, rows: rows,
                                        totals: ((s["totals"] as? [Any]) ?? []).compactMap { text($0) })
                if hockey { table = reorder(table, cols: raw == "goalies" ? goalieCols : skaterCols) }
                out.append(table)
            }
        }
        return out
    }

    /// Venue, attendance, officials, season series and the home team's win chance.
    private static func gameInfo(_ root: [String: Any], home: String) -> ([(String, String)], Double?) {
        var info: [(String, String)] = []
        let gi = root["gameInfo"] as? [String: Any] ?? [:]
        if let v = gi["venue"] as? [String: Any], let name = v["fullName"] as? String {
            let addr = v["address"] as? [String: Any]
            let place = [addr?["city"] as? String, addr?["state"] as? String ?? addr?["country"] as? String].compactMap { $0 }.joined(separator: ", ")
            info.append(("Venue", place.isEmpty ? name : "\(name), \(place)"))
        }
        if let n = gi["attendance"] as? Int, n > 0 { info.append(("Attendance", n.formatted())) }
        let refs = ((gi["officials"] as? [[String: Any]]) ?? []).compactMap { $0["displayName"] as? String ?? $0["fullName"] as? String }
        if !refs.isEmpty { info.append(("Officials", refs.prefix(4).joined(separator: ", "))) }
        if let series = (root["seasonseries"] as? [[String: Any]])?.first, let s = series["summary"] as? String, !s.isEmpty {
            info.append(("Season series", s))
        }
        // Live win probability (NFL, NBA, college) or the pre-game projection.
        var win: Double?
        if let last = (root["winprobability"] as? [[String: Any]])?.last, let p = last["homeWinPercentage"] as? Double { win = p }
        else if let pr = root["predictor"] as? [String: Any],
                let ht = pr["homeTeam"] as? [String: Any], let s = text(ht["gameProjection"]), let p = Double(s) { win = p / 100 }
        if let w = win, !(0...1).contains(w) { win = nil }
        return (info, win)
    }

    /// League table, by conference / division / group.
    static func standings(_ league: League) async throws -> [StandingsGroup] {
        if !league.tsdb.isEmpty { return [] }
        let root = try await get("/apis/v2/sports/\(league.path)/standings")
        var groups: [StandingsGroup] = []
        func walk(_ node: [String: Any]) {
            if let st = node["standings"] as? [String: Any], let entries = st["entries"] as? [[String: Any]], !entries.isEmpty {
                var columns: [String] = []
                let rows: [StandingsGroup.Row] = entries.map { e in
                    let t = e["team"] as? [String: Any] ?? [:]
                    let stats = e["stats"] as? [[String: Any]] ?? []
                    var vals: [String] = []
                    for name in league.standingsStats {
                        guard let s = stats.first(where: { $0["name"] as? String == name }) else { continue }
                        if columns.count < league.standingsStats.count, !columns.contains(where: { $0 == (s["abbreviation"] as? String ?? name) }) {
                            columns.append(s["abbreviation"] as? String ?? name)
                        }
                        vals.append(s["displayValue"] as? String ?? "")
                    }
                    let logo = ((t["logos"] as? [[String: Any]])?.first?["href"] as? String)
                    return .init(id: t["id"] as? String ?? UUID().uuidString, abbr: t["abbreviation"] as? String ?? "",
                                 name: t["shortDisplayName"] as? String ?? t["displayName"] as? String ?? "", logo: logo, values: vals)
                }
                groups.append(StandingsGroup(id: node["name"] as? String ?? UUID().uuidString,
                                             name: node["name"] as? String ?? league.name, columns: columns, rows: rows))
            }
            for child in node["children"] as? [[String: Any]] ?? [] { walk(child) }
        }
        walk(root)
        return groups
    }

    private static let isoMinutes: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = TimeZone(identifier: "UTC")
        f.dateFormat = "yyyy-MM-dd'T'HH:mm'Z'"
        return f
    }()
    private static let isoSeconds = ISO8601DateFormatter()

    static func parse(_ root: [String: Any], league: String) -> [SportsGame] {
        let events = root["events"] as? [[String: Any]] ?? []
        return events.compactMap { ev -> SportsGame? in
            guard let id = ev["id"] as? String,
                  let comp = (ev["competitions"] as? [[String: Any]])?.first,
                  let cs = comp["competitors"] as? [[String: Any]], cs.count >= 2 else { return nil }
            // The scoreboard has the status on the event, team schedules on the competition.
            let status = (ev["status"] as? [String: Any]) ?? (comp["status"] as? [String: Any]) ?? [:]
            let type = status["type"] as? [String: Any] ?? [:]
            let state: SportsGame.State
            switch type["state"] as? String {
            case "in": state = .live
            case "post": state = .final
            default: state = .pre
            }
            let home = cs.first { $0["homeAway"] as? String == "home" } ?? cs[0]
            let away = cs.first { $0["homeAway"] as? String == "away" } ?? cs[1]
            let dateStr = ev["date"] as? String ?? ""
            let start = isoMinutes.date(from: dateStr) ?? isoSeconds.date(from: dateStr) ?? Date()
            var networks: [String] = []
            for b in comp["broadcasts"] as? [[String: Any]] ?? [] {
                for n in b["names"] as? [String] ?? [] where !networks.contains(n) { networks.append(n) }
                if let media = b["media"] as? [String: Any], let n = media["shortName"] as? String, !networks.contains(n) { networks.append(n) }
            }
            var g = SportsGame(id: id, league: league, start: start, state: state,
                               detail: type["shortDetail"] as? String ?? "",
                               away: team(away), home: team(home), networks: networks)
            g.period = status["period"] as? Int ?? 0
            g.clock = (status["clock"] as? NSNumber)?.doubleValue ?? 0
            return g
        }
    }

    private static func string(_ v: Any?) -> String? {
        if let s = v as? String { return s }
        if let n = v as? NSNumber { return n.stringValue }
        if let d = v as? [String: Any] { return string(d["displayValue"] ?? d["value"]) }
        return nil
    }

    private static func team(_ c: [String: Any]) -> SportsTeam {
        let t = c["team"] as? [String: Any] ?? [:]
        let abbr = t["abbreviation"] as? String ?? "?"
        let record = (c["records"] as? [[String: Any]])?.first?["summary"] as? String
            ?? (c["record"] as? [[String: Any]])?.first?["displayValue"] as? String
        let names = ["shortDisplayName", "displayName", "name"].compactMap { t[$0] as? String }
        var keywords: [String] = []
        for n in names where n.count >= 4 && !keywords.contains(n) { keywords.append(n) }
        let logo = t["logo"] as? String ?? (t["logos"] as? [[String: Any]])?.first?["href"] as? String
        let lines = ((c["linescores"] as? [[String: Any]]) ?? []).compactMap { string($0["displayValue"] ?? $0["value"]) }
        return SportsTeam(id: string(t["id"]) ?? "", abbr: abbr,
                          name: t["shortDisplayName"] as? String ?? t["displayName"] as? String ?? abbr,
                          record: record, score: string(c["score"]),
                          logo: logo, color: t["color"] as? String, keywords: keywords, lines: lines)
    }
}

extension ESPN {
    /// Every team in a league, for picking My teams in Settings (ids match the score feed).
    static func teams(_ league: League) async throws -> [SportsTeam] {
        if !league.tsdb.isEmpty { return try await SportsDB.teams(league) }
        let root = try await get(base(league) + "/teams", ["limit": "1000"])
        let lg = ((root["sports"] as? [[String: Any]])?.first?["leagues"] as? [[String: Any]])?.first
        let list = (lg?["teams"] as? [[String: Any]] ?? []).compactMap { $0["team"] as? [String: Any] }
        return list.compactMap { t in
            guard let id = t["id"] as? String ?? (t["id"] as? Int).map(String.init) else { return nil }
            let abbr = t["abbreviation"] as? String ?? ""
            let name = t["displayName"] as? String ?? t["shortDisplayName"] as? String ?? abbr
            let logo = (t["logos"] as? [[String: Any]])?.first?["href"] as? String
            return SportsTeam(id: id, abbr: abbr, name: name, logo: logo, color: t["color"] as? String)
        }
        .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }
}

/// TheSportsDB (thesportsdb.com), for OHL and QMJHL, which ESPN doesn't cover. The free key gives
/// at most a few games per league per day and no box scores or standings; a personal key from
/// Settings > Sports lifts that.
enum SportsDB {
    private static let session: URLSession = {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.requestCachePolicy = .reloadIgnoringLocalCacheData
        cfg.timeoutIntervalForRequest = 12
        return URLSession(configuration: cfg)
    }()

    private static var key: String {
        let k = UserDefaults.standard.string(forKey: "sportsDBKey")?.trimmingCharacters(in: .whitespaces) ?? ""
        return k.isEmpty ? "123" : k
    }

    fileprivate static func events(_ path: String, _ field: String = "events") async throws -> [[String: Any]] {
        let url = URL(string: "https://www.thesportsdb.com/api/v1/json/\(key)/\(path)")!
        let (data, resp) = try await session.data(from: url)
        guard (resp as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
        let root = (try JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
        return root[field] as? [[String: Any]] ?? []
    }

    private static let ymd: DateFormatter = {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyyMMdd"; return f
    }()
    private static let utcDay: DateFormatter = {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = TimeZone(identifier: "UTC")
        f.dateFormat = "yyyy-MM-dd"; return f
    }()
    private static let stamp: DateFormatter = {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = TimeZone(identifier: "UTC")
        f.dateFormat = "yyyy-MM-dd'T'HH:mm:ss"; return f
    }()

    /// Games on a local day (yyyyMMdd). TheSportsDB dates are UTC, so evening games sit on the next UTC day.
    static func day(_ league: League, day: String) async throws -> [SportsGame] {
        guard let local = ymd.date(from: day) else { return [] }
        let next = local.addingTimeInterval(86_400)
        var out: [SportsGame] = []
        for d in [local, next] {
            let list = try await events("eventsday.php?d=\(utcDay.string(from: d))&l=\(league.tsdb)")
            out += list.compactMap { parse($0, league: league.id) }
        }
        let cal = Calendar.current
        var seen = Set<String>()
        return out.filter { cal.isDate($0.start, inSameDayAs: local) && seen.insert($0.id).inserted }
    }

    /// The league's badge (fetched once per run).
    static func badge(_ league: League) async -> String? {
        badgeLock.lock(); let cached = badges[league.id]; badgeLock.unlock()
        if let b = cached { return b }
        guard let url = URL(string: "https://www.thesportsdb.com/api/v1/json/\(key)/lookupleague.php?id=\(league.tsdb)"),
              let (data, _) = try? await session.data(from: url),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let l = (root["leagues"] as? [[String: Any]])?.first else { return nil }
        let b = [l["strBadge"] as? String, l["strLogo"] as? String].compactMap { $0 }.first { $0.hasPrefix("http") }
        badgeLock.lock(); badges[league.id] = .some(b); badgeLock.unlock()
        return b
    }
    nonisolated(unsafe) private static var badges: [String: String?] = [:]

    /// Every team in an OHL / QMJHL league (ids match the games' idHomeTeam / idAwayTeam).
    static func teams(_ league: League) async throws -> [SportsTeam] {
        var out: [String: SportsTeam] = [:]
        // A personal key lists the whole league. The free key answers this with another league's
        // teams, so those are dropped and the teams come from this season's games instead.
        for t in (try? await events("lookup_all_teams.php?id=\(league.tsdb)", "teams")) ?? [] {
            guard t["idLeague"] as? String == league.tsdb, let id = t["idTeam"] as? String, let name = t["strTeam"] as? String else { continue }
            let abbr = (t["strTeamShort"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? String(name.prefix(3)).uppercased()
            out[id] = SportsTeam(id: id, abbr: abbr, name: name, logo: t["strBadge"] as? String)
        }
        if out.isEmpty {
            let season = ((try? await events("lookupleague.php?id=\(league.tsdb)", "leagues"))?.first?["strCurrentSeason"] as? String) ?? ""
            var paths = ["eventspastleague.php?id=\(league.tsdb)", "eventsnextleague.php?id=\(league.tsdb)"]
            if !season.isEmpty { paths.insert("eventsseason.php?id=\(league.tsdb)&s=\(season)", at: 0) }
            for p in paths {
                for e in (try? await events(p)) ?? [] {
                    for side in ["Home", "Away"] {
                        guard let id = e["id\(side)Team"] as? String, !id.isEmpty, out[id] == nil,
                              let name = e["str\(side)Team"] as? String, !name.isEmpty else { continue }
                        out[id] = SportsTeam(id: id, abbr: String(name.prefix(3)).uppercased(), name: name, logo: e["str\(side)TeamBadge"] as? String)
                    }
                }
            }
        }
        return out.values.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }
    private static let badgeLock = NSLock()

    static func next(_ league: League, team: String) async throws -> [SportsGame] {
        Array(try await events("eventsnext.php?id=\(team)").compactMap { parse($0, league: league.id) }.prefix(5))
    }

    private static func abbr(_ name: String) -> String {
        String(name.split(separator: " ").first.map(String.init)?.prefix(3) ?? "?").uppercased()
    }

    private static func team(_ e: [String: Any], _ side: String) -> SportsTeam {
        let name = e["str\(side)Team"] as? String ?? "?"
        var keywords = [name]
        if let last = name.split(separator: " ").last.map(String.init), last.count >= 4, last != name { keywords.append(last) }
        let score = e["int\(side)Score"].flatMap { v -> String? in
            if let s = v as? String { return s }; if let n = v as? NSNumber { return n.stringValue }; return nil
        }
        return SportsTeam(id: e["id\(side)Team"] as? String ?? "", abbr: abbr(name), name: name, record: nil,
                          score: score, logo: e["str\(side)TeamBadge"] as? String, color: nil, keywords: keywords)
    }

    static func parse(_ e: [String: Any], league: String) -> SportsGame? {
        guard let id = e["idEvent"] as? String else { return nil }
        let start = (e["strTimestamp"] as? String).flatMap { stamp.date(from: String($0.prefix(19))) } ?? Date()
        let status = (e["strStatus"] as? String ?? "").trimmingCharacters(in: .whitespaces)
        let up = status.uppercased()
        let state: SportsGame.State
        var detail = status
        if (e["strPostponed"] as? String) == "yes" || up.hasPrefix("POST") || up == "PST" {
            state = .final; detail = "Postponed"
        } else if ["FT", "AOT", "AP", "AET", "PEN", "MATCH FINISHED", "FINISHED", "AWD"].contains(up) {
            state = .final; detail = up == "FT" || up.contains("FINISH") ? "Final" : "Final/\(up == "AP" ? "SO" : "OT")"
        } else if up.isEmpty || up == "NS" || up == "TBD" || up == "NOT STARTED" {
            state = start.timeIntervalSinceNow < -15 * 60 && e["intHomeScore"] as? String != nil ? .final : .pre
            if state == .final { detail = "Final" }
        } else {
            state = .live
            if let p = e["strProgress"] as? String, !p.isEmpty { detail = "\(status) \(p)" }
        }
        var g = SportsGame(id: "tsdb" + id, league: league, start: start, state: state, detail: detail,
                           away: team(e, "Away"), home: team(e, "Home"), networks: [])
        if state == .live { g.period = Int(up.prefix(1)) ?? 0 }
        return g
    }
}

/// A heads-up shown in any tab: a favourite team's game starting, a close game, or a reminder.
struct SportsAlert: Identifiable, Equatable {
    let id = UUID()
    let title: String
    let message: String
    let game: SportsGame
}

/// Scores for the Sports section. Only enabled leagues are downloaded. While Sports is open all of
/// them refresh; elsewhere only what alerts need (your teams' leagues, or every league when
/// close-game alerts are on for all). Each league refreshes on its own schedule: every 30 seconds
/// while it has a game on (60 s in the background), every minute when a game is about to start,
/// otherwise every 10 minutes.
@MainActor
final class SportsStore: ObservableObject {
    /// Day offset (0 today, 1 tomorrow) -> league id -> games.
    @Published private(set) var games: [Int: [String: [SportsGame]]] = [:]
    @Published private(set) var failed: Set<String> = []
    /// Why scores last failed to load, for the screen.
    @Published private(set) var failReason: String?
    @Published private(set) var updated: Date?
    @Published var dayOffset = 0 {
        didSet { if dayOffset != oldValue { Task { await refreshDue() } } }
    }
    /// Sports is on screen.
    @Published var visible = false {
        didSet { if visible && !oldValue { Task { await refreshDue() } } }
    }
    @Published var alert: SportsAlert?
    /// A game to watch as soon as Sports opens (from an alert).
    @Published var pendingWatch: SportsGame?
    /// Games picked for Multiview (up to 4).
    @Published var multi: [SportsGame] = []

    /// League logos from the score feeds (league id -> URL), kept between runs.
    @Published private(set) var leagueLogos: [String: String] =
        (UserDefaults.standard.dictionary(forKey: "sportsLeagueLogos") as? [String: String]) ?? [:]

    /// "league:teamId" of favourite teams.
    @Published private(set) var favorites: Set<String> = Set(UserDefaults.standard.stringArray(forKey: "sportsFavorites") ?? [])
    @Published private(set) var reminders: [SportsGame] = {
        guard let d = UserDefaults.standard.data(forKey: "sportsReminders") else { return [] }
        return (try? JSONDecoder().decode([SportsGame].self, from: d)) ?? []
    }()

    private var due: [String: Date] = [:]
    private var today = SportsStore.dayKey(0)
    private var alerted: Set<String> = []

    private static let dayFormat: DateFormatter = {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyyMMdd"; return f
    }()

    static func date(_ offset: Int) -> Date { Calendar.current.date(byAdding: .day, value: offset, to: Date()) ?? Date() }
    static func dayKey(_ offset: Int) -> String { dayFormat.string(from: date(offset)) }

    var enabled: [League] { League.all.filter { !AppSettings.shared.sportsOff.contains($0.id) } }

    func games(_ league: String, day: Int? = nil) -> [SportsGame] { games[day ?? dayOffset]?[league] ?? [] }
    func isLoaded(_ league: String, day: Int? = nil) -> Bool { games[day ?? dayOffset]?[league] != nil }

    // MARK: Favourites and reminders

    func isFavorite(_ team: SportsTeam, league: String) -> Bool { favorites.contains("\(league):\(team.id)") }
    func isFavorite(_ g: SportsGame) -> Bool { isFavorite(g.away, league: g.league) || isFavorite(g.home, league: g.league) }

    func toggleFavorite(_ team: SportsTeam, league: String) {
        guard !team.id.isEmpty else { return }
        let k = "\(league):\(team.id)"
        if favorites.contains(k) { favorites.remove(k) } else { favorites.insert(k) }
        UserDefaults.standard.set(Array(favorites), forKey: "sportsFavorites")
    }

    func hasReminder(_ g: SportsGame) -> Bool { reminders.contains { $0.id == g.id } }

    func toggleReminder(_ g: SportsGame) {
        if hasReminder(g) { reminders.removeAll { $0.id == g.id } } else { reminders.append(g) }
        saveReminders()
    }

    private func saveReminders() {
        if let d = try? JSONEncoder().encode(reminders) { UserDefaults.standard.set(d, forKey: "sportsReminders") }
    }

    /// Favourite teams' games first, then the usual order.
    func sortedForYou(_ list: [SportsGame]) -> [SportsGame] {
        list.sorted { a, b in
            let fa = isFavorite(a), fb = isFavorite(b)
            return fa != fb ? fa : SportsGame.order(a, b)
        }
    }

    /// Today's games for the ticker: your teams, then live, finished, upcoming.
    var tickerGames: [SportsGame] {
        let all = enabled.flatMap { games($0.id, day: 0) }
        let rank: (SportsGame.State) -> Int = { $0 == .live ? 0 : ($0 == .final ? 1 : 2) }
        return all.sorted {
            let fa = isFavorite($0), fb = isFavorite($1)
            if fa != fb { return fa }
            return rank($0.state) != rank($1.state) ? rank($0.state) < rank($1.state) : $0.start < $1.start
        }
    }

    // MARK: Refreshing

    /// Runs for as long as the app is open.
    func run() async {
        while !Task.isCancelled {
            let key = Self.dayKey(0)
            if key != today { today = key; games = [:]; failed = []; due = [:]; alerted = [] }   // past midnight: start a new day
            checkReminders()
            await refreshDue()
            try? await Task.sleep(for: .seconds(5))
        }
    }

    func refreshNow() async {
        due = [:]
        await refreshDue()
    }

    /// Leagues to keep fresh right now.
    private var wanted: [League] {
        if visible { return enabled }
        let mode = AppSettings.shared.sportsAlerts
        if mode == "off" { return [] }
        if mode == "all" { return enabled }
        let favLeagues = Set(favorites.compactMap { $0.split(separator: ":").first.map(String.init) })
        return enabled.filter { favLeagues.contains($0.id) }
    }

    private func refreshDue() async {
        let now = Date()
        // Today always (the ticker and alerts), plus the day being viewed.
        let days = visible ? Array(Set([0, dayOffset])).sorted() : [0]
        var jobs: [(Int, League)] = []
        for d in days {
            for l in wanted where (due["\(d):\(l.id)"] ?? .distantPast) <= now { jobs.append((d, l)) }
        }
        guard !jobs.isEmpty else { return }
        let background = !visible
        await withTaskGroup(of: (Int, String, [SportsGame]?, String?, String?).self) { group in
            for (d, l) in jobs {
                let key = Self.dayKey(d)
                group.addTask {
                    do {
                        let r = try await ESPN.scoreboard(l, day: key)
                        return (d, l.id, r.games, r.logo, nil)
                    } catch { return (d, l.id, nil, nil, error.localizedDescription) }
                }
            }
            for await (d, id, result, logo, why) in group {
                let k = "\(d):\(id)"
                if let logo, leagueLogos[id] != logo {
                    leagueLogos[id] = logo
                    UserDefaults.standard.set(leagueLogos, forKey: "sportsLeagueLogos")
                }
                if let result {
                    games[d, default: [:]][id] = result.sorted(by: SportsGame.order)
                    failed.remove(k)
                    if d == 0 { checkAlerts(result) }
                } else {
                    failed.insert(k)
                    failReason = why
                }
                var wait = interval(result)
                if background { wait = max(wait, 60) }
                due[k] = Date().addingTimeInterval(wait)
            }
        }
        updated = Date()
    }

    private func interval(_ list: [SportsGame]?) -> TimeInterval {
        guard let list else { return 60 }
        if list.contains(where: { $0.state == .live }) { return 30 }
        if list.contains(where: { $0.state == .pre && $0.start.timeIntervalSinceNow < 15 * 60 }) { return 60 }
        return 600
    }

    func hasFailed(_ league: String) -> Bool { failed.contains("\(dayOffset):\(league)") }

    /// What to say instead of "no games" when scores for some of `leagues` didn't load; nil when they all did.
    func failure(_ leagues: [League], day: Int? = nil) -> String? {
        let d = day ?? dayOffset
        let bad = leagues.filter { failed.contains("\(d):\($0.id)") }
        if bad.isEmpty { return nil }
        if bad.count == leagues.count { return "Couldn't load scores" }
        if bad.count <= 3 { return "Couldn't load \(bad.map(\.name).joined(separator: ", ")) scores" }
        return "Couldn't load scores for \(bad.count) of your \(leagues.count) leagues"
    }

    // MARK: Alerts

    private func checkAlerts(_ list: [SportsGame]) {
        let mode = AppSettings.shared.sportsAlerts
        guard mode != "off" else { return }
        for g in list where g.state == .live {
            let fav = isFavorite(g)
            // Kick-off: a favourite's game that started in the last 15 minutes.
            if fav, !alerted.contains("k" + g.id), g.start.timeIntervalSinceNow > -15 * 60 {
                alerted.insert("k" + g.id)
                show(SportsAlert(title: "\(g.title) has started", message: g.networks.first.map { "On \($0)" } ?? "Live now", game: g))
            }
            if g.isClose, fav || mode == "all", !alerted.contains("c" + g.id) {
                alerted.insert("c" + g.id)
                show(SportsAlert(title: "Close game: \(g.away.abbr) \(g.away.score ?? "") – \(g.home.abbr) \(g.home.score ?? "")",
                                 message: "\(g.detail) · \(League.byId[g.league]?.short ?? "")", game: g))
            }
        }
    }

    /// Reminders fire five minutes before the start.
    private func checkReminders() {
        let now = Date()
        for g in reminders where g.start.timeIntervalSince(now) <= 5 * 60 {
            reminders.removeAll { $0.id == g.id }
            saveReminders()
            if g.start.timeIntervalSince(now) > -30 * 60 {
                show(SportsAlert(title: "Starting soon: \(g.title)", message: "\(Fmt.time(g.start))" + (g.networks.first.map { " · \($0)" } ?? ""), game: g))
            }
        }
    }

    private func show(_ a: SportsAlert) { alert = a }
}
