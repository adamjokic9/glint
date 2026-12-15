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

    /// Words that identify this league's package groups in a playlist ("NHL Center Ice", "NBA League Pass").
    var packageKeys: [String] {
        switch id {
        case "ncaab", "ncaaf": return ["ncaa", "college"]
        case "epl": return ["premierleague", "epl"]
        case "ucl": return ["championsleague", "ucl"]
        case "uel": return ["europaleague", "uel"]
        case "laliga": return ["laliga"]
        case "seriea": return ["seriea"]
        case "bundesliga": return ["bundesliga"]
        case "ligue1": return ["ligue1"]
        default: return [id]
        }
    }

    static let all: [League] = [
        League(id: "nba", name: "NBA", short: "NBA", sport: "Basketball", path: "basketball/nba", icon: "basketball.fill"),
        League(id: "nhl", name: "NHL", short: "NHL", sport: "Hockey", path: "hockey/nhl", icon: "hockey.puck.fill"),
        League(id: "nfl", name: "NFL", short: "NFL", sport: "Football", path: "football/nfl", icon: "football.fill"),
        League(id: "mlb", name: "MLB", short: "MLB", sport: "Baseball", path: "baseball/mlb", icon: "baseball.fill"),
        League(id: "ncaab", name: "College Basketball", short: "NCAAB", sport: "Basketball", path: "basketball/mens-college-basketball", icon: "basketball.fill"),
        League(id: "ncaaf", name: "College Football", short: "NCAAF", sport: "Football", path: "football/college-football", icon: "football.fill"),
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
}

struct SportsTeam: Hashable {
    var abbr: String
    var name: String
    var record: String?
    var score: String?
    var logo: String?
    var color: String?
    /// Names to look for in channel names and guide titles ("Celtics", "Boston Celtics", "Blue Devils").
    var keywords: [String] = []
}

struct SportsGame: Identifiable, Hashable {
    enum State: Int { case live = 0, pre = 1, final = 2 }
    let id: String
    let league: String
    let start: Date
    let state: State
    /// ESPN's short status, e.g. "4:12 - 3rd", "Halftime", "Final/OT".
    let detail: String
    let away: SportsTeam
    let home: SportsTeam
    let networks: [String]

    /// Live first, then upcoming by start time, then finished.
    static func order(_ a: SportsGame, _ b: SportsGame) -> Bool {
        if a.state != b.state { return a.state.rawValue < b.state.rawValue }
        return a.start < b.start
    }
}

enum ESPN {
    private static let session: URLSession = {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.requestCachePolicy = .reloadIgnoringLocalCacheData
        cfg.timeoutIntervalForRequest = 12
        cfg.httpMaximumConnectionsPerHost = 4
        return URLSession(configuration: cfg)
    }()

    /// Games of one league on one day (yyyyMMdd).
    static func scoreboard(_ league: League, day: String) async throws -> [SportsGame] {
        var c = URLComponents(string: "https://site.api.espn.com/apis/site/v2/sports/\(league.path)/scoreboard")!
        c.queryItems = [URLQueryItem(name: "dates", value: day), URLQueryItem(name: "limit", value: "200")]
        let (data, resp) = try await session.data(from: c.url!)
        guard (resp as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
        let id = league.id
        return try await Task.detached(priority: .utility) { try parse(data, league: id) }.value
    }

    private static let isoMinutes: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = TimeZone(identifier: "UTC")
        f.dateFormat = "yyyy-MM-dd'T'HH:mm'Z'"
        return f
    }()
    private static let isoSeconds = ISO8601DateFormatter()

    static func parse(_ data: Data, league: String) throws -> [SportsGame] {
        guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [] }
        let events = root["events"] as? [[String: Any]] ?? []
        return events.compactMap { ev -> SportsGame? in
            guard let id = ev["id"] as? String,
                  let comp = (ev["competitions"] as? [[String: Any]])?.first,
                  let cs = comp["competitors"] as? [[String: Any]], cs.count >= 2 else { return nil }
            let type = ((ev["status"] as? [String: Any])?["type"] as? [String: Any]) ?? [:]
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
            }
            return SportsGame(id: id, league: league, start: start, state: state,
                              detail: type["shortDetail"] as? String ?? "",
                              away: team(away), home: team(home), networks: networks)
        }
    }

    private static func team(_ c: [String: Any]) -> SportsTeam {
        let t = c["team"] as? [String: Any] ?? [:]
        let abbr = t["abbreviation"] as? String ?? "?"
        var score = c["score"] as? String
        if score == nil, let n = c["score"] as? NSNumber { score = n.stringValue }
        let record = (c["records"] as? [[String: Any]])?.first?["summary"] as? String
        let names = ["shortDisplayName", "displayName", "name"].compactMap { t[$0] as? String }
        var keywords: [String] = []
        for n in names where n.count >= 4 && !keywords.contains(n) { keywords.append(n) }
        return SportsTeam(abbr: abbr,
                          name: t["shortDisplayName"] as? String ?? t["displayName"] as? String ?? abbr,
                          record: record, score: score,
                          logo: t["logo"] as? String, color: t["color"] as? String, keywords: keywords)
    }
}

/// Scores for the Sports section. Only enabled leagues are downloaded, and only while the
/// Sports screen is open. Each league refreshes on its own schedule: every 30 seconds while
/// it has a game on, every minute when a game is about to start, otherwise every 10 minutes.
@MainActor
final class SportsStore: ObservableObject {
    /// Day offset (0 today, 1 tomorrow) -> league id -> games.
    @Published private(set) var games: [Int: [String: [SportsGame]]] = [:]
    @Published private(set) var failed: Set<String> = []
    @Published private(set) var updated: Date?
    @Published var dayOffset = 0 {
        didSet { if dayOffset != oldValue { Task { await refreshDue() } } }
    }

    private var due: [String: Date] = [:]
    private var today = SportsStore.dayKey(0)

    private static let dayFormat: DateFormatter = {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyyMMdd"; return f
    }()

    static func date(_ offset: Int) -> Date { Calendar.current.date(byAdding: .day, value: offset, to: Date()) ?? Date() }
    static func dayKey(_ offset: Int) -> String { dayFormat.string(from: date(offset)) }

    var enabled: [League] { League.all.filter { !AppSettings.shared.sportsOff.contains($0.id) } }

    func games(_ league: String, day: Int? = nil) -> [SportsGame] { games[day ?? dayOffset]?[league] ?? [] }
    func isLoaded(_ league: String, day: Int? = nil) -> Bool { games[day ?? dayOffset]?[league] != nil }

    /// Today's games for the ticker: live, then finished, then upcoming.
    var tickerGames: [SportsGame] {
        let all = enabled.flatMap { games($0.id, day: 0) }
        let rank: (SportsGame.State) -> Int = { $0 == .live ? 0 : ($0 == .final ? 1 : 2) }
        return all.sorted { rank($0.state) != rank($1.state) ? rank($0.state) < rank($1.state) : $0.start < $1.start }
    }

    /// Runs while the Sports screen is open.
    func run() async {
        while !Task.isCancelled {
            let key = Self.dayKey(0)
            if key != today { today = key; games = [:]; due = [:] }   // past midnight: start a new day
            await refreshDue()
            try? await Task.sleep(for: .seconds(5))
        }
    }

    func refreshNow() async {
        due = [:]
        await refreshDue()
    }

    private func refreshDue() async {
        let now = Date()
        // Today always (the ticker), plus the day being viewed.
        let days = Array(Set([0, dayOffset])).sorted()
        var jobs: [(Int, League)] = []
        for d in days {
            for l in enabled where (due["\(d):\(l.id)"] ?? .distantPast) <= now { jobs.append((d, l)) }
        }
        guard !jobs.isEmpty else { return }
        await withTaskGroup(of: (Int, String, [SportsGame]?).self) { group in
            for (d, l) in jobs {
                let key = Self.dayKey(d)
                group.addTask { (d, l.id, try? await ESPN.scoreboard(l, day: key)) }
            }
            for await (d, id, result) in group {
                let k = "\(d):\(id)"
                if let result {
                    games[d, default: [:]][id] = result.sorted(by: SportsGame.order)
                    failed.remove(k)
                } else {
                    failed.insert(k)
                }
                due[k] = Date().addingTimeInterval(interval(result))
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
}
