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
    /// Checked just now: true = the stream answers with video, false = it doesn't, nil = not checked.
    var streaming: Bool? = nil
    var id: String { channel.id }

    static let sure = 70
}

extension LiveStore {
    /// True when the channel's stream answers right now and sends data (event and package
    /// channels are often off the air outside game time). Opens one connection briefly.
    nonisolated static func streamAnswers(_ url: URL) async -> Bool {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 4
        cfg.timeoutIntervalForResource = 6
        cfg.requestCachePolicy = .reloadIgnoringLocalCacheData
        let session = URLSession(configuration: cfg)
        defer { session.invalidateAndCancel() }
        var n = 0
        do {
            let (bytes, resp) = try await session.bytes(from: url)
            guard (resp as? HTTPURLResponse)?.statusCode == 200 else { return false }
            // A few TS packets (or the start of an HLS playlist) means it's on the air.
            for try await _ in bytes { n += 1; if n >= 1880 { break } }
            return n > 0
        } catch {
            return n >= 188
        }
    }

    /// Puts a channel that is actually streaming first: checks the likely channels in order (at
    /// most four) and stops at the first one on the air. Channels found off the air go last.
    func verifyStreams(_ matches: [GameMatch]) async -> [GameMatch] {
        // With a one-stream account the check takes the only connection: the provider then refuses
        // or delays the real stream, which made Watch slow. Rely on the 15 s fallback instead.
        if maxConnections <= 1 { return matches }
        var out = matches
        var checked = 0
        for i in out.indices {
            if checked >= 4 || (i > 0 && out[i].score < 40) { break }
            checked += 1
            let ok = await Self.streamAnswers(api.liveURL(out[i].channel))
            out[i].streaming = ok
            if ok { break }
        }
        return out.filter { $0.streaming != false } + out.filter { $0.streaming == false }
    }

    /// Big sports channels that often carry games the US listing doesn't mention (Canada, UK, etc.).
    nonisolated private static let sportsNetworks = [
        "tsn", "sportsnet", "tvasports", "rds", "nbatv", "nhlnetwork", "mlbnetwork", "nflnetwork",
        "skysports", "tntsports", "dazn", "bein", "espn", "fs1", "foxsports", "cbssports", "nbcsports",
    ]
    nonisolated private static let noise = ["us", "usa", "ca", "uk", "hd", "fhd", "uhd", "sd", "4k", "hevc", "backup", "raw", "east", "west"]

    /// Channels showing `game`: channels named after both teams (league package and event channels),
    /// then channels whose guide lists the game (the league's package groups first, then its TV
    /// networks and big sports channels). Looks up the guide for at most 60 channels, so it's
    /// quick and light on the provider. Hidden groups are searched too; PIN-locked ones aren't.
    func findChannels(for game: SportsGame) async -> [GameMatch] {
        let locked = Set(categories.filter { isLocked($0) }.map(\.id))
        let all = channels, cats = categories
        // Scanning a big playlist takes a moment, so it runs off the main thread.
        let m = await Task.detached(priority: .userInitiated) {
            Self.matchNames(game: game, categories: cats, locked: locked, channels: all)
        }.value
        var found = m.found
        let candidates = m.candidates, pool = m.pool
        func hits(_ text: String) -> Int { Self.hits(text, away: m.away, home: m.home) }

        // When to look in the guide: now for a game that's on, shortly after kick-off otherwise.
        let at = game.state == .live ? Date() : max(Date(), game.start.addingTimeInterval(10 * 60))
        // Guide lookups: 12 at a time (a new one starts as each finishes), and at most 5 seconds in
        // all. Waiting for every batch of 8 in turn is what made Watch take 10+ seconds.
        func use(_ ch: Channel, _ base: Int, _ list: [Programme]?) {
            if let list, nowNext[ch.id] == nil { nowNext[ch.id] = list }
            let p = list?.first { $0.start <= at && $0.end > at }
            let n = p.map { hits($0.title + " " + $0.description) } ?? 0
            let score = n == 2 ? 100 : (n == 1 ? 70 : base)
            if score > found[ch.id]?.score ?? 0 { found[ch.id] = GameMatch(channel: ch, score: score, programme: p?.title) }
        }
        var lookups: [(Channel, Int)] = []
        for (ch, base) in candidates {
            if let cached = nowNext[ch.id], cached.contains(where: { $0.start <= at && $0.end > at }) { use(ch, base, cached) }
            else { lookups.append((ch, base)) }
        }
        let deadline = Date().addingTimeInterval(5)
        await withTaskGroup(of: (Channel, Int, [Programme]?)?.self) { group in
            guard !lookups.isEmpty else { return }
            var next = 0, running = 0
            let api = self.api
            while next < lookups.count && running < 12 {
                let (ch, base) = lookups[next]; next += 1; running += 1
                group.addTask { (ch, base, try? await api.shortEPG(ch.id, limit: 4)) }
            }
            group.addTask { try? await Task.sleep(for: .seconds(5)); return nil }   // the time limit
            while let r = await group.next() {
                guard let r else { break }   // time's up
                running -= 1
                use(r.0, r.1, r.2)
                if next < lookups.count && Date() < deadline {
                    let (ch, base) = lookups[next]; next += 1; running += 1
                    group.addTask { (ch, base, try? await api.shortEPG(ch.id, limit: 4)) }
                }
                if running == 0 { break }
            }
            group.cancelAll()
        }
        // Channels never looked up (time ran out) still count by name.
        for (ch, base) in lookups where found[ch.id] == nil && base > 0 {
            found[ch.id] = GameMatch(channel: ch, score: base, programme: nil)
        }

        let order = Dictionary(pool.enumerated().map { ($1.id, $0) }, uniquingKeysWith: { a, _ in a })
        return found.values.sorted {
            if $0.score != $1.score { return $0.score > $1.score }
            let q0 = Self.qualityRank($0.channel.name), q1 = Self.qualityRank($1.channel.name)
            if q0 != q1 { return q0 > q1 }
            return (order[$0.id] ?? 0) < (order[$1.id] ?? 0)
        }
    }

    private struct NameMatches {
        var found: [String: GameMatch]
        var candidates: [(Channel, Int)]
        var pool: [Channel]
        var away: [String]
        var home: [String]
    }

    nonisolated private static func hits(_ text: String, away: [String], home: [String]) -> Int {
        let c = compact(text)
        return (away.contains { c.contains($0) } ? 1 : 0) + (home.contains { c.contains($0) } ? 1 : 0)
    }

    nonisolated private static func matchNames(game: SportsGame, categories: [Category], locked: Set<String>, channels: [Channel]) -> NameMatches {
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
        func hits(_ text: String) -> Int { Self.hits(text, away: away, home: home) }

        var found: [String: GameMatch] = [:]
        let abbrs = (game.away.abbr.uppercased(), game.home.abbr.uppercased())
        for ch in pool {
            // Event channels ("NBA 03: Boston Celtics vs New York Knicks"), and in the league's
            // package groups also short names ("NHL 05: TOR @ MTL").
            let words = Set(ch.name.uppercased().split { !$0.isLetter && !$0.isNumber }.map(String.init))
            if hits(ch.name) == 2 || (packages.contains(ch.categoryId) && words.contains(abbrs.0) && words.contains(abbrs.1)) {
                found[ch.id] = GameMatch(channel: ch, score: Self.eventScore(ch.name), programme: nil)
            }
        }

        // Channels to check in the guide: the league's package channels, the game's networks,
        // then the big sports channels.
        // Streaming-only services ("ESPN+", "Peacock") aren't TV channels: never a sure match.
        let nets = game.networks.map { (Self.compact($0), $0.contains("+")) }.filter { $0.0.count >= 2 }
        var netHits: [(Channel, Int)] = [], pkgHits: [(Channel, Int)] = [], bigHits: [(Channel, Int)] = []
        for ch in pool where found[ch.id] == nil {
            let c = Self.compact(ch.name)
            let words = Self.words(ch.name)
            // The network must start a word: "NBC 4 New York" is NBC, "CNBC" and "MSNBC" are not.
            if let n = nets.first(where: { n in words.contains { $0.hasPrefix(n.0) } || words.joined().hasPrefix(n.0) }) {
                if !n.1 && Self.stripNoise(ch.name) == n.0 {
                    // The national network the game is listed on ("NBC", "US: NBC HD"): it's on there.
                    found[ch.id] = GameMatch(channel: ch, score: 95, programme: nil)
                } else {
                    netHits.append((ch, 20))
                }
            } else if packages.contains(ch.categoryId) {
                pkgHits.append((ch, 40))
            } else if Self.sportsNetworks.contains(where: { c.contains($0) }) {
                bigHits.append((ch, 0))
            }
        }
        // A big league package group used to fill all 60 guide checks, so the network the game is
        // on never got looked at. Give each kind its own share.
        var candidates = Array(netHits.prefix(24)) + Array(pkgHits.prefix(28))
        candidates += bigHits.prefix(max(0, 60 - candidates.count))

        return NameMatches(found: found, candidates: candidates, pool: pool, away: away, home: home)
    }

    /// A channel named after both teams. Placeholder event channels ("Next | Capitals vs Stars …",
    /// replays) often show a slate, so they rank below the network on the card (95); PPV event
    /// channels rank just below it too.
    nonisolated private static func eventScore(_ name: String) -> Int {
        let w = Set(name.lowercased().split { !$0.isLetter && !$0.isNumber }.map(String.init))
        if !w.isDisjoint(with: ["next", "replay", "replays", "upcoming", "soon"]) { return 35 }
        if w.contains("ppv") { return 85 }
        return 90
    }

    /// Lower-case words of a channel name without country and quality tags ("US: NBC HD" → nbc).
    nonisolated private static func words(_ name: String) -> [String] {
        name.lowercased().split { !$0.isLetter && !$0.isNumber }.map(String.init).filter { !noise.contains($0) }
    }

    nonisolated private static func stripNoise(_ name: String) -> String { words(name).joined() }

    /// Prefer HD versions of the same channel.
    nonisolated private static func qualityRank(_ name: String) -> Int {
        let n = name.lowercased()
        if n.contains("fhd") || n.contains("1080") { return 3 }
        if n.contains("hd") { return 2 }
        if n.contains("4k") || n.contains("uhd") { return 1 }   // heavy streams last among HD
        return 0
    }
}

// MARK: - Horse racing

extension LiveStore {
    /// Horse racing channels in the playlist (TVG, FanDuel TV, Racing TV, Sky Sports Racing…) and
    /// every channel in a "Horse Racing" group. No free feed has North American racecards, so
    /// Racing in Sports is built from the channels and their guide.
    func racingChannels() async -> [Channel] {
        let locked = Set(categories.filter { isLocked($0) }.map(\.id))
        let all = channels, cats = categories
        return await Task.detached(priority: .userInitiated) {
            Self.matchRacing(categories: cats, locked: locked, channels: all)
        }.value
    }

    nonisolated static let racingKeys = ["fanduelracing", "fandueltv", "racingtv", "skysportsracing", "attheraces",
                                         "horseracing", "hrtv", "racinguk", "woodbine", "equidia", "skyracing",
                                         "racingcom", "tvgnetwork", "tvg2"]

    nonisolated static func isRacing(_ name: String) -> Bool {
        let lower = name.lowercased()
        let compact = String(lower.filter { $0.isLetter || $0.isNumber })
        if racingKeys.contains(where: { compact.contains($0) }) { return true }
        // "TVG" on its own word, so "TVGuide" isn't racing.
        return lower.split(whereSeparator: { !$0.isLetter && !$0.isNumber }).contains { $0 == "tvg" }
    }

    nonisolated private static func matchRacing(categories: [Category], locked: Set<String>, channels: [Channel]) -> [Channel] {
        let racingGroups = Set(categories.filter { c in
            let n = c.name.lowercased()
            return n.contains("horse") || n.contains("racing tv") || n.contains("turf")
        }.map(\.id))
        var seen = Set<String>()
        var out: [Channel] = []
        for ch in channels where !locked.contains(ch.categoryId) {
            guard racingGroups.contains(ch.categoryId) || isRacing(ch.name) else { continue }
            let key = ch.name.lowercased().filter { $0.isLetter || $0.isNumber }
            if seen.insert(key).inserted { out.append(ch) }
            if out.count >= 60 { break }
        }
        return out
    }
}
