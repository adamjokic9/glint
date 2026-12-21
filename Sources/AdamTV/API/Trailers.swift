import Foundation

/// What the browse preview shows for one title: a wide image, a short plot and its YouTube trailers.
struct TrailerInfo: Sendable {
    let backdrop: String      // full TMDB image URL or ""
    let overview: String
    let youtube: [String]     // YouTube video ids, best first (the next is tried if one won't embed)
    static let none = TrailerInfo(backdrop: "", overview: "", youtube: [])
}

/// Netflix-style previews while browsing Movies and Series: looks the title up on TMDB (the
/// provider's TMDB id, else name + year) and picks its trailer. Same logic as Fire Stick Trailers.kt.
actor Trailers {
    static let shared = Trailers()
    private var cache: [String: TrailerInfo] = [:]
    private var order: [String] = []

    func cached(_ key: String) -> TrailerInfo? { cache[key] }

    /// `kind` is "vod" or "series". A title TMDB doesn't know gives an empty result.
    func lookup(kind: String, id: String, tmdb: String, name: String, year: Int, key apiKey: String) async -> TrailerInfo {
        let k = kind + ":" + id
        if let c = cache[k] { return c }
        guard !apiKey.isEmpty else { return .none }
        // No answer (network, or the mouse moved on): ask again next time instead of remembering "nothing".
        guard let info = await Self.fetch(kind: kind, tmdb: tmdb, name: name, year: year, key: apiKey) else { return .none }
        cache[k] = info; order.append(k)
        if order.count > 300 { cache[order.removeFirst()] = nil }
        return info
    }

    private static func fetch(kind: String, tmdb: String, name: String, year: Int, key: String) async -> TrailerInfo? {
        let t = kind == "vod" ? "movie" : "tv"
        let given = tmdb.trimmingCharacters(in: .whitespaces)
        var tid: String? = (!given.isEmpty && given != "0" && given.allSatisfy(\.isNumber)) ? given : nil
        if tid == nil { tid = await search(t, name: name, year: year, key: key) }
        guard let tid, let o = await Trending.tmdbJSON("\(t)/\(tid)?append_to_response=videos&include_video_language=en,null", key: key)
        else { return nil }
        let backdrop = (o["backdrop_path"] as? String).flatMap { $0.hasPrefix("/") ? "https://image.tmdb.org/t/p/w780" + $0 : nil } ?? ""
        let videos = ((o["videos"] as? [String: Any])?["results"] as? [[String: Any]] ?? [])
            .filter { ($0["site"] as? String) == "YouTube" && !(($0["key"] as? String) ?? "").isEmpty }
        // Trailers first, then teasers; official and English ones before fan uploads and dubs.
        func rank(_ v: [String: Any]) -> Int {
            let type: Int
            switch v["type"] as? String { case "Trailer": type = 0; case "Teaser": type = 1; case "Clip": type = 3; case "Featurette": type = 4; default: type = 5 }
            let official = (v["official"] as? Bool) == true ? 0 : 1
            let langCode = v["iso_639_1"] as? String ?? ""
            let lang = (langCode == "en" || langCode.isEmpty) ? 0 : 1
            return type * 4 + lang * 2 + official
        }
        var seen = Set<String>()
        let keys = videos.sorted { rank($0) < rank($1) }.compactMap { $0["key"] as? String }.filter { seen.insert($0).inserted }
        return TrailerInfo(backdrop: backdrop, overview: o["overview"] as? String ?? "", youtube: Array(keys.prefix(4)))
    }

    /// TMDB id for a playlist title: the first search hit within a year of the playlist's year.
    private static func search(_ t: String, name: String, year: Int, key: String) async -> String? {
        let q = TitleMatch.norm(name)
        guard !q.isEmpty, let enc = q.addingPercentEncoding(withAllowedCharacters: .alphanumerics) else { return nil }
        let yearParam = year > 0 ? (t == "movie" ? "&year=\(year)" : "&first_air_date_year=\(year)") : ""
        func hits(_ extra: String) async -> [[String: Any]] {
            (await Trending.tmdbJSON("search/\(t)?query=\(enc)&include_adult=false" + extra, key: key))?["results"] as? [[String: Any]] ?? []
        }
        var results = await hits(yearParam)
        if results.isEmpty && !yearParam.isEmpty { results = await hits("") }   // the playlist's year is sometimes off
        func y(_ r: [String: Any]) -> Int { Int(((r["release_date"] as? String) ?? (r["first_air_date"] as? String) ?? "").prefix(4)) ?? 0 }
        let pick = results.first { year == 0 || y($0) == 0 || abs(y($0) - year) <= 1 } ?? results.first
        if let n = pick?["id"] as? Int { return String(n) }
        return pick?["id"] as? String
    }
}
