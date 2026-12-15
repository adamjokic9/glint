import Foundation

/// A channel that may be showing a game, best first.
struct GameMatch: Identifiable, Hashable {
    let channel: Channel
    /// 100 = the guide says it's this game; 90 = a channel named after both teams;
    /// 70 = the guide names one of the teams; below that = a league package or TV network channel
    /// we couldn't confirm.
    let score: Int
    /// What the guide says is on at game time, if we looked.
    let programme: String?
    var id: String { channel.id }

    static let sure = 70
}

extension LiveStore {
    /// Big sports channels that often carry games the US listing doesn't mention (Canada, UK, etc.).
    private static let sportsNetworks = [
        "tsn", "sportsnet", "tvasports", "rds", "nbatv", "nhlnetwork", "mlbnetwork", "nflnetwork",
        "skysports", "tntsports", "dazn", "bein", "espn", "fs1", "foxsports", "cbssports", "nbcsports",
    ]
    private static let noise = ["us", "usa", "ca", "uk", "hd", "fhd", "uhd", "sd", "4k", "hevc", "backup", "raw", "east", "west"]

    /// Channels showing `game`: channels named after both teams (league package and event channels),
    /// then channels whose guide lists the game (the league's package groups first, then its TV
    /// networks and big sports channels). Looks up the guide for at most 60 channels, so it's
    /// quick and light on the provider. Hidden groups are searched too; PIN-locked ones aren't.
    func findChannels(for game: SportsGame) async -> [GameMatch] {
        let locked = Set(categories.filter { isLocked($0) }.map(\.id))
        let pool = channels.filter { !locked.contains($0.categoryId) }
        let keys = League.byId[game.league]?.packageKeys ?? []
        let packages = Set(categories.filter { c in
            let n = Self.compact(c.name)
            let words = c.name.lowercased().split { !$0.isLetter && !$0.isNumber }.map(String.init)
            // Short keys ("nhl", "epl") must be whole words, so "Replays" isn't an EPL group.
            return keys.contains { $0.count <= 4 ? words.contains($0) : n.contains($0) }
        }.map(\.id))
        let away = game.away.keywords.map(Self.compact).filter { $0.count >= 4 }
        let home = game.home.keywords.map(Self.compact).filter { $0.count >= 4 }
        func hits(_ text: String) -> Int {
            let c = Self.compact(text)
            return (away.contains { c.contains($0) } ? 1 : 0) + (home.contains { c.contains($0) } ? 1 : 0)
        }

        var found: [String: GameMatch] = [:]
        let abbrs = (game.away.abbr.uppercased(), game.home.abbr.uppercased())
        for ch in pool {
            // Event channels ("NBA 03: Boston Celtics vs New York Knicks"), and in the league's
            // package groups also short names ("NHL 05: TOR @ MTL").
            let words = Set(ch.name.uppercased().split { !$0.isLetter && !$0.isNumber }.map(String.init))
            if hits(ch.name) == 2 || (packages.contains(ch.categoryId) && words.contains(abbrs.0) && words.contains(abbrs.1)) {
                found[ch.id] = GameMatch(channel: ch, score: 90, programme: nil)
            }
        }

        // Channels to check in the guide: the league's package channels, the game's networks,
        // then the big sports channels.
        let nets = game.networks.map(Self.compact).filter { $0.count >= 2 }
        var candidates: [(Channel, Int)] = []
        for ch in pool where found[ch.id] == nil {
            let c = Self.compact(ch.name)
            if packages.contains(ch.categoryId) {
                candidates.append((ch, 40))
            } else if let n = nets.first(where: { c.contains($0) }) {
                candidates.append((ch, Self.stripNoise(ch.name) == n ? 30 : 20))
            } else if Self.sportsNetworks.contains(where: { c.contains($0) }) {
                candidates.append((ch, 0))
            }
        }
        candidates.sort { $0.1 > $1.1 }
        candidates = Array(candidates.prefix(60))

        // When to look in the guide: now for a game that's on, shortly after kick-off otherwise.
        let at = game.state == .live ? Date() : max(Date(), game.start.addingTimeInterval(10 * 60))
        var i = 0
        while i < candidates.count {
            let batch = Array(candidates[i..<min(i + 8, candidates.count)])
            await withTaskGroup(of: (Channel, Int, [Programme]?).self) { group in
                for (ch, base) in batch {
                    if let cached = nowNext[ch.id], cached.contains(where: { $0.start <= at && $0.end > at }) {
                        group.addTask { (ch, base, cached) }
                    } else {
                        group.addTask { [api] in (ch, base, try? await api.shortEPG(ch.id, limit: 4)) }
                    }
                }
                for await (ch, base, list) in group {
                    if let list, nowNext[ch.id] == nil { nowNext[ch.id] = list }
                    let p = list?.first { $0.start <= at && $0.end > at }
                    let n = p.map { hits($0.title + " " + $0.description) } ?? 0
                    let score = n == 2 ? 100 : (n == 1 ? 70 : base)
                    if score > 0 { found[ch.id] = GameMatch(channel: ch, score: score, programme: p?.title) }
                }
            }
            i += 8
        }

        let order = Dictionary(pool.enumerated().map { ($1.id, $0) }, uniquingKeysWith: { a, _ in a })
        return found.values.sorted {
            if $0.score != $1.score { return $0.score > $1.score }
            let q0 = Self.qualityRank($0.channel.name), q1 = Self.qualityRank($1.channel.name)
            if q0 != q1 { return q0 > q1 }
            return (order[$0.id] ?? 0) < (order[$1.id] ?? 0)
        }
    }

    private static func stripNoise(_ name: String) -> String {
        let words = name.lowercased().split { !$0.isLetter && !$0.isNumber }.map(String.init)
        return words.filter { !noise.contains($0) }.joined()
    }

    /// Prefer HD versions of the same channel.
    private static func qualityRank(_ name: String) -> Int {
        let n = name.lowercased()
        if n.contains("fhd") || n.contains("1080") { return 3 }
        if n.contains("hd") { return 2 }
        if n.contains("4k") || n.contains("uhd") { return 1 }   // heavy streams last among HD
        return 0
    }
}
