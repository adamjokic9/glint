import Foundation

/// One title from TMDB's charts.
struct TMDBTitle: Codable, Hashable, Sendable {
    let id: Int
    let title: String
    let original: String
    let year: Int
    let poster: String   // full image URL or ""
    let rating: Double
}

private struct TrendingCache: Codable {
    let region: String
    let fetched: Date
    let items: [TMDBTitle]
}

/// "Trending in Canada": TMDB's daily charts for movies and TV, refreshed at most once a day and
/// cached on disk. Needs the user's own free TMDB key (Settings > Movies & Series); nothing is
/// fetched without one. Same logic as the Fire Stick app's Trending.kt.
@MainActor
final class Trending: ObservableObject {
    static let shared = Trending()

    /// Country code and its name, for Settings.
    static let regions: [(String, String)] = [
        ("CA", "Canada"), ("US", "United States"), ("GB", "United Kingdom"), ("AU", "Australia"), ("IE", "Ireland"),
        ("FR", "France"), ("DE", "Germany"), ("NL", "Netherlands"), ("RS", "Serbia"), ("HR", "Croatia"),
    ]

    /// How the row heading names the country ("Trending in the UK").
    static func regionName(_ code: String) -> String {
        switch code {
        case "US": return "the US"
        case "GB": return "the UK"
        case "NL": return "the Netherlands"
        default: return regions.first { $0.0 == code }?.1 ?? code
        }
    }

    /// The rows: "top" (Trending in <country>), then one per streaming service.
    static let lists = ["top", "netflix", "prime"]
    /// TMDB watch-provider ids (Prime Video is 9 in some countries, 119 in others).
    private static let providers = ["netflix": "8", "prime": "9%7C119"]

    static func listTitle(_ list: String, region: String) -> String {
        switch list {
        case "netflix": return "Top on Netflix in " + regionName(region)
        case "prime": return "Top on Prime Video in " + regionName(region)
        default: return "Trending in " + regionName(region)
        }
    }

    /// Key built into the app by CI (empty in local builds). A key typed in Settings wins.
    static let builtInKey = Bundle.main.object(forInfoDictionaryKey: "ATVTMDBKey") as? String ?? ""
    static func apiKey() -> String {
        let own = AppSettings.shared.tmdbKey.trimmingCharacters(in: .whitespacesAndNewlines)
        return own.isEmpty ? builtInKey : own
    }
    static var hasKey: Bool { !apiKey().isEmpty }

    /// What an empty Trending row says: why there's nothing to show.
    static func emptyMessage(region: String) -> String {
        let s = shared.status
        if !hasKey { return "See what's popular in \(regionName(region)) right now: add your free TMDB key in Settings > Movies & Series." }
        if s.isEmpty { return "Loading what's popular in \(regionName(region))…" }
        if !s.hasPrefix("Updated") { return s }
        return "None of today's popular titles are in your playlist."
    }

    /// Rows switched on in Settings.
    static func enabledLists() -> [String] {
        lists.filter { $0 == "top" || AppSettings.shared.trendingServices.contains($0) }
    }

    /// Charts by "kind:list", e.g. "vod:netflix".
    @Published var charts: [String: [TMDBTitle]] = [:]
    /// Last result, shown in Settings.
    @Published var status = ""

    private var running: Set<String> = []

    /// Loads every enabled chart for "vod" or "series": from disk if under a day old, else from TMDB.
    func ensure(_ kind: String, force: Bool = false) async {
        let s = AppSettings.shared
        let key = Self.apiKey()
        let region = s.trendingRegion
        guard s.showTrending, !key.isEmpty, !running.contains(kind) else { return }
        running.insert(kind)
        defer { running.remove(kind) }
        for list in Self.enabledLists() {
            let id = kind + ":" + list
            let cacheKey = "tmdb4-\(kind)-\(list)-\(region)"
            let cached = await DiskCache.shared.read(cacheKey, as: TrendingCache.self)
            if let cached, charts[id]?.isEmpty ?? true { charts[id] = cached.items }
            if !force, let cached, Date().timeIntervalSince(cached.fetched) < 86_400 { continue }
            do {
                var items = try await Self.fetch(kind: kind, list: list, region: region, key: key)
                // Netflix publishes its real weekly Top 10 per country: put it first, then fill from TMDB.
                if list == "netflix" { items = (await netflixTop10(region)[kind] ?? []) + items }
                if !items.isEmpty {
                    charts[id] = items
                    await DiskCache.shared.write(cacheKey, TrendingCache(region: region, fetched: Date(), items: items))
                }
                status = "Updated " + Date().formatted(date: .omitted, time: .shortened)
            } catch {
                status = (error as? LocalizedError)?.errorDescription ?? "Couldn't reach TMDB."
                if error is KeyRejected { break }
            }
        }
    }

    /// Drop the charts in memory (after the key or country changes) so the next load starts fresh.
    func reset() { charts = [:]; status = "" }

    // MARK: TMDB

    struct KeyRejected: LocalizedError {
        var errorDescription: String? { "TMDB didn't accept that key. Check it in Settings > Movies & Series." }
    }

    /// Mixes several TMDB lists into one ranking. "Popular on streaming in <country>" counts most,
    /// then today's trending titles and the country's popular list.
    nonisolated static func fetch(kind: String, list: String, region: String, key: String) async throws -> [TMDBTitle] {
        let t = kind == "vod" ? "movie" : "tv"
        // News, talk, reality and soaps crowd the TV charts but aren't what people browse for.
        let skipGenres: Set<Int> = [10763, 10764, 10766, 10767]
        // Plain "popularity" favours long-running shows and old favourites. Keep it to what's current:
        // shows with an episode out in the last ~2 months, movies released in the last ~18 months.
        let f = DateFormatter(); f.dateFormat = "yyyy-MM-dd"; f.locale = Locale(identifier: "en_US_POSIX")
        func ago(_ days: Double) -> String { f.string(from: Date().addingTimeInterval(-days * 86_400)) }
        let tvSkip = t == "tv" ? "&air_date.gte=\(ago(60))&without_genres=10763,10764,10766,10767" : "&primary_release_date.gte=\(ago(540))"
        let sources: [(String, Int, Double)]
        if let provider = providers[list] {
            // Current titles on that service in the country. A negative weight only boosts titles already
            // found (here: the ones trending this week), so hyped new releases rise to the top.
            let base = "discover/\(t)?watch_region=\(region)&with_watch_providers=\(provider)&with_watch_monetization_types=flatrate&sort_by=popularity.desc&include_adult=false"
            var s: [(String, Int, Double)]
            if t == "tv" {
                // New shows (premiered in the last 2 years) count most; new seasons of older shows a bit.
                let fresh = base + "&first_air_date.gte=\(ago(730))" + tvSkip
                s = [(fresh, 1, 1.0), (fresh, 2, 1.0), (base + "&air_date.gte=\(ago(30))&without_genres=10763,10764,10766,10767", 1, 0.4)]
            } else {
                s = [(base + tvSkip, 1, 1.0), (base + tvSkip, 2, 1.0)]
            }
            s += [("trending/\(t)/day", 1, -1.0), ("trending/\(t)/week", 1, -1.0), ("trending/\(t)/week", 2, -1.0)]
            sources = s
        } else {
            sources = topSources(t, region: region, tvSkip: tvSkip)
        }
        return try await rank(sources, key: key, skipGenres: skipGenres)
    }

    private nonisolated static func topSources(_ t: String, region: String, tvSkip: String) -> [(String, Int, Double)] {
        var discover = "discover/\(t)?watch_region=\(region)&with_watch_monetization_types=flatrate%7Cfree%7Cads%7Crent&sort_by=popularity.desc&include_adult=false"
        discover += tvSkip
        // What people are watching today counts most, then this week, then what's popular on streaming.
        var sources: [(String, Int, Double)] = [
            ("trending/\(t)/day", 1, 1.0), ("trending/\(t)/day", 2, 1.0),
            ("trending/\(t)/week", 1, 0.8), ("trending/\(t)/week", 2, 0.8),
            (discover, 1, 0.7), (discover, 2, 0.7),
        ]
        if t == "movie" { sources += [("movie/now_playing?region=\(region)", 1, 0.4)] }
        return sources
    }

    private nonisolated static func rank(_ sources: [(String, Int, Double)], key: String, skipGenres: Set<Int>) async throws -> [TMDBTitle] {
        var score: [Int: Double] = [:]
        var byId: [Int: TMDBTitle] = [:]
        var order: [Int] = []
        for (path, page, weight) in sources {
            guard let results = try await fetchPage(path, page: page, key: key) else { continue }
            for (i, o) in results.enumerated() {
                let genres = (o["genre_ids"] as? [Any])?.compactMap { ($0 as? NSNumber)?.intValue } ?? []
                if genres.contains(where: skipGenres.contains) { continue }
                if (o["adult"] as? Bool) == true { continue }
                guard let id = (o["id"] as? NSNumber)?.intValue else { continue }
                if weight < 0 && byId[id] == nil { continue }
                let rank = (page - 1) * 20 + i
                score[id, default: 0] += abs(weight) * Double(80 - min(rank, 79)) / 80
                if byId[id] == nil {
                    let title = (o["title"] as? String) ?? (o["name"] as? String) ?? ""
                    let original = (o["original_title"] as? String) ?? (o["original_name"] as? String) ?? ""
                    let date = (o["release_date"] as? String) ?? (o["first_air_date"] as? String) ?? ""
                    let poster = (o["poster_path"] as? String).flatMap { $0.hasPrefix("/") ? "https://image.tmdb.org/t/p/w342" + $0 : nil } ?? ""
                    let rating = (o["vote_average"] as? NSNumber)?.doubleValue ?? 0
                    byId[id] = TMDBTitle(id: id, title: title, original: original, year: Int(date.prefix(4)) ?? 0, poster: poster, rating: rating)
                    order.append(id)
                }
            }
        }
        return order.sorted { (score[$0] ?? 0) > (score[$1] ?? 0) }.compactMap { byId[$0] }
    }

    /// The Netflix file being read or last read. Movies and Series share one download.
    private var netflix: (region: String, started: Date, lists: Task<[String: [TMDBTitle]], Never>)?

    private func netflixTop10(_ region: String) async -> [String: [TMDBTitle]] {
        if let n = netflix, n.region == region, Date().timeIntervalSince(n.started) < 43_200 {
            let lists = await n.lists.value
            if !lists.isEmpty { return lists }
        }
        let read = Task.detached(priority: .utility) { await Self.readTop10(region) }
        netflix = (region, Date(), read)
        return await read.value
    }

    /// Netflix's official weekly Top 10 for the country (tudum/top10 data file, updated Tuesdays), in rank
    /// order, by "vod" and "series". The titles have no TMDB id, so they match the playlist by name.
    /// Empty if it can't be read. The file holds every country and week (tens of MB); a country's rows sit
    /// together, newest week first, so reading stops as soon as that week is complete.
    private nonisolated static func readTop10(_ region: String) async -> [String: [TMDBTitle]] {
        guard let url = URL(string: "https://www.netflix.com/tudum/top10/data/all-weeks-countries.tsv"),
              let (bytes, resp) = try? await URLSession.shared.bytes(from: url),
              (resp as? HTTPURLResponse)?.statusCode == 200 else { return [:] }
        defer { bytes.task.cancel() }
        var cols: [Int] = []   // country, week, category, rank, title
        var week = ""
        var best: [String: [Int: String]] = [:]
        do {
            for try await line in bytes.lines {
                if !cols.isEmpty && !line.contains("\t\(region)\t") { continue }   // cheap skip of other countries
                let f = line.components(separatedBy: "\t")
                if cols.isEmpty {
                    cols = ["country_iso2", "week", "category", "weekly_rank", "show_title"].compactMap { f.firstIndex(of: $0) }
                    if cols.count < 5 { return [:] }
                    continue
                }
                guard f.count > cols.max()!, f[cols[0]] == region, let rank = Int(f[cols[3]]) else { continue }
                if f[cols[1]] < week { break }
                if f[cols[1]] > week { week = f[cols[1]]; best = [:] }
                best[f[cols[2]].hasPrefix("Films") ? "vod" : "series", default: [:]][rank] = f[cols[4]]
            }
        } catch { return [:] }
        return best.mapValues { ranks in
            ranks.sorted { $0.key < $1.key }.enumerated().map { i, r in
                TMDBTitle(id: -(i + 1), title: r.value, original: r.value, year: 0, poster: "", rating: 0)
            }
        }
    }

    /// One TMDB v3 call returning the whole JSON object (used by trailer previews). Nil on any failure.
    nonisolated static func tmdbJSON(_ path: String, key: String) async -> [String: Any]? {
        let bearer = key.count > 60 && key.filter { $0 == "." }.count == 2
        var url = "https://api.themoviedb.org/3/" + path + (path.contains("?") ? "&" : "?") + "language=en-US"
        if !bearer { url += "&api_key=" + (key.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? key) }
        guard let u = URL(string: url) else { return nil }
        var req = URLRequest(url: u, timeoutInterval: 15)
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        if bearer { req.setValue("Bearer " + key, forHTTPHeaderField: "Authorization") }
        guard let (data, resp) = try? await URLSession.shared.data(for: req),
              (resp as? HTTPURLResponse)?.statusCode == 200 else { return nil }
        return try? JSONSerialization.jsonObject(with: data) as? [String: Any]
    }

    private nonisolated static func fetchPage(_ path: String, page: Int, key: String) async throws -> [[String: Any]]? {
        // A v4 "read access token" is a long JWT and goes in a header; a v3 API key goes in the URL.
        let bearer = key.count > 60 && key.filter { $0 == "." }.count == 2
        var url = "https://api.themoviedb.org/3/" + path + (path.contains("?") ? "&" : "?") + "page=\(page)&language=en-US"
        if !bearer { url += "&api_key=" + (key.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? key) }
        guard let u = URL(string: url) else { return nil }
        var req = URLRequest(url: u, timeoutInterval: 15)
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        if bearer { req.setValue("Bearer " + key, forHTTPHeaderField: "Authorization") }
        let (data, resp) = try await URLSession.shared.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if code == 401 { throw KeyRejected() }
        guard code == 200, let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        return root["results"] as? [[String: Any]]
    }
}

/// Finds the provider's copy of each chart title: by TMDB id first, then by cleaned-up title and year.
enum TitleMatch {
    private static func re(_ pattern: String) -> NSRegularExpression { try! NSRegularExpression(pattern: pattern) }
    private static let prefixes = [
        re(#"^\s*[\[(|]\s*[^\])|]{1,12}\s*[\])|]\s*[-:|]?\s*"#),
        re(#"^\s*[A-Z0-9][A-Z0-9+]{1,5}(?:\s[A-Z0-9+]{2,5})?\s*[-|–]\s+"#),
        re(#"^\s*[A-Z]{2}:\s+"#),
    ]
    private static let extras = [
        re(#"[(\[]\s*(19|20)\d{2}\s*[)\]]"#),
        re(#"\s[-–|]\s*(19|20)\d{2}\s*$"#),
        re(#"\[[^\]]*\]"#),
    ]
    private static let tags = re(#"\b(4k|uhd|fhd|hd|sd|hevc|h265|x265|1080p|720p|2160p|multi|multisub|vostfr|subbed|dubbed|imax)\b"#)
    private static let nonWord = re(#"[^a-z0-9]+"#)

    private static func replace(_ s: inout String, _ re: NSRegularExpression, with: String) {
        s = re.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: with)
    }

    /// "EN - Dune: Part Two (2024) [4K]" -> "dune part two"
    static func norm(_ raw: String) -> String {
        var s = raw
        for _ in 0..<2 { for p in prefixes { replace(&s, p, with: "") } }
        for e in extras { replace(&s, e, with: " ") }
        s = s.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: nil).lowercased()
        s = s.replacingOccurrences(of: "&", with: " and ")
        replace(&s, tags, with: " ")
        replace(&s, nonWord, with: " ")
        s = s.trimmingCharacters(in: .whitespaces)
        if s.hasPrefix("the ") { s.removeFirst(4) }
        return s
    }

    /// The provider's titles ready to look up; built once and shared by all the chart rows.
    struct Index<T: VODTitle>: Sendable {
        private var byTmdb: [String: [T]] = [:]
        private var byName: [String: [T]] = [:]

        init(_ items: [T], blocked: Set<String>) {
            for x in items where !blocked.contains(x.categoryId) {
                let t = x.tmdb.trimmingCharacters(in: .whitespaces)
                if !t.isEmpty && t != "0" { byTmdb[t, default: []].append(x) }
                byName[norm(x.name), default: []].append(x)
            }
        }

        /// Chart titles the provider has, in chart order, at most `limit`. Each provider item is used once.
        func match(_ chart: [TMDBTitle], limit: Int) -> [T] {
            var used = Set<String>()
            var out: [T] = []
            for c in chart {
                if out.count >= limit { break }
                var cands = byTmdb[String(c.id)] ?? []
                if cands.isEmpty {
                    let keys = Set([norm(c.title), norm(c.original)]).filter { !$0.isEmpty }
                    cands = keys.flatMap { byName[$0] ?? [] }.filter { c.year == 0 || $0.year == 0 || abs($0.year - c.year) <= 1 }
                    // Prefer an exact year, so a remake doesn't stand in for the original.
                    cands = cands.filter { $0.year == c.year } + cands.filter { $0.year != c.year }
                }
                guard let pick = cands.first(where: { !used.contains($0.id) }) else { continue }
                used.insert(pick.id)
                out.append(pick)
            }
            return out
        }
    }
}
