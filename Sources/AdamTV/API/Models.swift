import Foundation

struct Credentials: Codable, Equatable {
    var server: String   // e.g. http://example.com:8080
    var username: String
    var password: String
}

/// Xtream panels return ids and numbers as either strings or numbers. This accepts both.
struct Flex: Codable, Hashable {
    let value: String

    init(_ value: String) { self.value = value }

    init(from decoder: Decoder) throws {
        let c = try decoder.singleValueContainer()
        if let s = try? c.decode(String.self) { value = s }
        else if let i = try? c.decode(Int.self) { value = String(i) }
        else if let d = try? c.decode(Double.self) { value = String(d) }
        else if let b = try? c.decode(Bool.self) { value = b ? "1" : "0" }
        else { value = "" }
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.singleValueContainer()
        try c.encode(value)
    }
}

extension KeyedDecodingContainer {
    func flex(_ key: Key) -> String {
        ((try? decodeIfPresent(Flex.self, forKey: key)) ?? nil)?.value ?? ""
    }
    func str(_ key: Key) -> String {
        ((try? decodeIfPresent(String.self, forKey: key)) ?? nil) ?? flex(key)
    }
}

struct Category: Codable, Identifiable, Hashable, Sendable {
    let id: String
    let name: String

    enum CodingKeys: String, CodingKey { case category_id, category_name }

    init(id: String, name: String) { self.id = id; self.name = name }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = c.flex(.category_id)
        name = c.str(.category_name)
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .category_id)
        try c.encode(name, forKey: .category_name)
    }
}

struct Channel: Codable, Identifiable, Hashable, Sendable {
    let id: String
    let num: String
    let name: String
    let logo: String
    let categoryId: String
    let epgId: String
    let hasArchive: Bool

    enum CodingKeys: String, CodingKey {
        case stream_id, num, name, stream_icon, category_id, epg_channel_id, tv_archive
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = c.flex(.stream_id)
        num = c.flex(.num)
        name = c.str(.name).trimmingCharacters(in: .whitespaces)
        logo = c.str(.stream_icon)
        categoryId = c.flex(.category_id)
        epgId = c.str(.epg_channel_id)
        hasArchive = c.flex(.tv_archive) == "1"
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .stream_id)
        try c.encode(num, forKey: .num)
        try c.encode(name, forKey: .name)
        try c.encode(logo, forKey: .stream_icon)
        try c.encode(categoryId, forKey: .category_id)
        try c.encode(epgId, forKey: .epg_channel_id)
        try c.encode(hasArchive ? "1" : "0", forKey: .tv_archive)
    }
}

/// What movies and series share, so browsing, sorting and chart matching are written once.
protocol VODTitle: Codable, Identifiable, Hashable, Sendable where ID == String {
    var id: String { get }
    var name: String { get }
    var image: String { get }
    var categoryId: String { get }
    var plot: String { get }
    var rating: String { get }
    var added: Double { get }
    var year: Int { get }
    var tmdb: String { get }
}

struct Movie: VODTitle {
    var image: String { poster }
    var plot: String { "" }
    let id: String
    let name: String
    let poster: String
    let categoryId: String
    let rating: String
    let container: String
    let added: Double     // unix time the provider added it
    let year: Int         // release year (0 = unknown)
    let tmdb: String      // TMDB id, when the provider lists it

    enum CodingKeys: String, CodingKey {
        case stream_id, name, stream_icon, category_id, rating, container_extension, added, year, release_date, releaseDate, tmdb, tmdb_id
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = c.flex(.stream_id)
        name = c.str(.name)
        poster = c.str(.stream_icon)
        categoryId = c.flex(.category_id)
        rating = c.flex(.rating)
        let ext = c.str(.container_extension)
        container = ext.isEmpty ? "mp4" : ext
        added = Double(c.flex(.added)) ?? 0
        year = releaseYear(c.flex(.year), c.str(.release_date), c.str(.releaseDate), name: name)
        let t = c.flex(.tmdb)
        tmdb = t.isEmpty ? c.flex(.tmdb_id) : t
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .stream_id)
        try c.encode(name, forKey: .name)
        try c.encode(poster, forKey: .stream_icon)
        try c.encode(categoryId, forKey: .category_id)
        try c.encode(rating, forKey: .rating)
        try c.encode(container, forKey: .container_extension)
        try c.encode(String(Int(added)), forKey: .added)
        try c.encode(String(year), forKey: .year)
        try c.encode(tmdb, forKey: .tmdb)
    }
}

struct Series: VODTitle {
    var image: String { cover }
    let id: String
    let name: String
    let cover: String
    let categoryId: String
    let plot: String
    let rating: String
    let added: Double     // last_modified from the provider
    let year: Int
    let tmdb: String

    enum CodingKeys: String, CodingKey {
        case series_id, name, cover, category_id, plot, rating, last_modified, year, release_date, releaseDate, tmdb, tmdb_id
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = c.flex(.series_id)
        name = c.str(.name)
        cover = c.str(.cover)
        categoryId = c.flex(.category_id)
        plot = c.str(.plot)
        rating = c.flex(.rating)
        added = Double(c.flex(.last_modified)) ?? 0
        year = releaseYear(c.flex(.year), c.str(.release_date), c.str(.releaseDate), name: name)
        let t = c.flex(.tmdb)
        tmdb = t.isEmpty ? c.flex(.tmdb_id) : t
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .series_id)
        try c.encode(name, forKey: .name)
        try c.encode(cover, forKey: .cover)
        try c.encode(categoryId, forKey: .category_id)
        try c.encode(plot, forKey: .plot)
        try c.encode(rating, forKey: .rating)
        try c.encode(String(Int(added)), forKey: .last_modified)
        try c.encode(String(year), forKey: .year)
        try c.encode(tmdb, forKey: .tmdb)
    }
}

/// Best guess at a release year: explicit year, a release date, or "(2005)" in the title.
/// Runs three times for every title in the playlist, so it scans the bytes instead of using a regex.
func releaseYear(_ candidates: String..., name: String) -> Int {
    for c in candidates { if let y = firstYear(c, inParens: false) { return y } }
    return firstYear(name, inParens: true) ?? 0
}

private func firstYear(_ s: String, inParens: Bool) -> Int? {
    let b = Array(s.utf8)
    guard b.count >= (inParens ? 6 : 4) else { return nil }
    let digits = UInt8(ascii: "0")...UInt8(ascii: "9")
    for i in (inParens ? 1 : 0)...(b.count - (inParens ? 5 : 4)) {
        let century = b[i] == UInt8(ascii: "1") && b[i + 1] == UInt8(ascii: "9") || b[i] == UInt8(ascii: "2") && b[i + 1] == UInt8(ascii: "0")
        guard century, digits.contains(b[i + 2]), digits.contains(b[i + 3]) else { continue }
        if inParens && (b[i - 1] != UInt8(ascii: "(") || b[i + 4] != UInt8(ascii: ")")) { continue }
        return b[i..<(i + 4)].reduce(0) { $0 * 10 + Int($1 - digits.lowerBound) }
    }
    return nil
}

/// Sort orders offered in Movies and Series.
enum VODSort: String, CaseIterable, Identifiable {
    case provider, added, newest, oldest, rating, az, za
    var id: String { rawValue }
    var title: String {
        switch self {
        case .provider: return "Default order"
        case .added: return "Recently added"
        case .newest: return "Release year (newest)"
        case .oldest: return "Release year (oldest)"
        case .rating: return "Rating (highest)"
        case .az: return "Name (A–Z)"
        case .za: return "Name (Z–A)"
        }
    }

    /// Unknown values go last.
    func apply<T: VODTitle>(_ list: [T]) -> [T] {
        switch self {
        case .provider: return list
        case .added: return list.sorted { $0.added > $1.added }
        case .newest: return list.sorted { $0.year > $1.year }
        case .oldest: return list.sorted { ($0.year == 0 ? Int.max : $0.year) < ($1.year == 0 ? Int.max : $1.year) }
        case .rating: return list.map { ($0, Double($0.rating) ?? 0) }.sorted { $0.1 > $1.1 }.map(\.0)
        case .az: return list.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
        case .za: return list.sorted { $0.name.localizedStandardCompare($1.name) == .orderedDescending }
        }
    }
}

struct Episode: Decodable, Identifiable, Hashable {
    let id: String
    let title: String
    let episodeNum: Int
    let season: Int
    let container: String
    let plot: String
    /// Still from the episode (info.movie_image), if the provider has one.
    let image: String
    /// "48 min", from info.duration ("00:48:12") or info.duration_secs.
    let length: String
    /// Air date as the provider wrote it (info.releasedate / air_date).
    let airDate: String

    enum CodingKeys: String, CodingKey { case id, title, episode_num, season, container_extension, info }
    enum InfoKeys: String, CodingKey { case plot, movie_image, duration, duration_secs, releasedate, air_date }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = c.flex(.id)
        title = c.str(.title)
        episodeNum = Int(c.flex(.episode_num)) ?? 0
        season = Int(c.flex(.season)) ?? 0
        let ext = c.str(.container_extension)
        container = ext.isEmpty ? "mp4" : ext
        if let info = try? c.nestedContainer(keyedBy: InfoKeys.self, forKey: .info) {
            plot = info.str(.plot)
            image = info.str(.movie_image)
            let secs = Int(info.flex(.duration_secs)) ?? Episode.seconds(info.str(.duration))
            length = secs >= 60 ? "\(secs / 60) min" : ""
            let d = info.str(.releasedate)
            airDate = d.isEmpty ? info.str(.air_date) : d
        } else { plot = ""; image = ""; length = ""; airDate = "" }
    }

    /// "00:48:12" or "48:12" -> seconds.
    static func seconds(_ hms: String) -> Int {
        let parts = hms.split(separator: ":").compactMap { Int($0) }
        return parts.reduce(0) { $0 * 60 + $1 }
    }
}

extension Episode {
    /// Providers often name episodes "EN - Show (2005) - S01E01 - Title". Show just "Title".
    var shortTitle: String {
        if let r = title.range(of: #"S\d{1,2}E\d{1,3}\s*[-–:]\s*"#, options: .regularExpression) {
            let rest = title[r.upperBound...].trimmingCharacters(in: .whitespaces)
            if !rest.isEmpty { return rest }
        }
        return title.isEmpty ? "Episode \(episodeNum)" : title
    }
}

struct SeriesInfo: Decodable {
    let seasons: [Int: [Episode]]
    /// Wide background picture(s) for the series page (info.backdrop_path), may be empty.
    let backdrops: [String]
    let genre: String

    enum CodingKeys: String, CodingKey { case episodes, info }
    enum InfoKeys: String, CodingKey { case backdrop_path, genre }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        if let info = try? c.nestedContainer(keyedBy: InfoKeys.self, forKey: .info) {
            if let list = try? info.decode([String].self, forKey: .backdrop_path) {
                backdrops = list.filter { !$0.isEmpty }
            } else {
                let one = info.str(.backdrop_path)
                backdrops = one.isEmpty ? [] : [one]
            }
            genre = info.str(.genre)
        } else { backdrops = []; genre = "" }
        // Usually {"1": [...], "2": [...]}, occasionally an array of arrays.
        if let dict = try? c.decode([String: [Episode]].self, forKey: .episodes) {
            var out: [Int: [Episode]] = [:]
            for (k, v) in dict { out[Int(k) ?? 0] = v.sorted { $0.episodeNum < $1.episodeNum } }
            seasons = out
        } else if let arr = try? c.decode([[Episode]].self, forKey: .episodes) {
            var out: [Int: [Episode]] = [:]
            for list in arr { if let s = list.first?.season { out[s] = list } }
            seasons = out
        } else { seasons = [:] }
    }

    /// Every episode in watching order.
    var all: [Episode] {
        var seen = Set<String>()
        return seasons.keys.sorted().flatMap { seasons[$0] ?? [] }.filter { seen.insert($0.id).inserted }
    }

    /// The episode after this one, going on to the next season. Nil after the last one.
    func after(_ episodeId: String) -> Episode? {
        let list = all
        guard let i = list.firstIndex(where: { $0.id == episodeId }), i + 1 < list.count else { return nil }
        return list[i + 1]
    }
}

struct Programme: Decodable, Identifiable, Hashable {
    let id: String
    let title: String
    let description: String
    let start: Date
    let end: Date

    enum CodingKeys: String, CodingKey { case id, title, description, start_timestamp, stop_timestamp }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        // Optional guide time shift from Settings (hours).
        let shift = UserDefaults.standard.double(forKey: "epgShiftHours") * 3600
        let s = (Double(c.flex(.start_timestamp)) ?? 0) + shift
        let e = (Double(c.flex(.stop_timestamp)) ?? 0) + shift
        start = Date(timeIntervalSince1970: s)
        end = Date(timeIntervalSince1970: e)
        id = c.flex(.id) + "-" + String(Int(s))
        title = Programme.b64(c.str(.title))
        description = Programme.b64(c.str(.description))
    }

    /// Xtream sends EPG text base64-encoded.
    static func b64(_ s: String) -> String {
        guard let d = Data(base64Encoded: s), let t = String(data: d, encoding: .utf8) else { return s }
        return t
    }

    var progress: Double {
        let total = end.timeIntervalSince(start)
        guard total > 0 else { return 0 }
        return min(max(Date().timeIntervalSince(start) / total, 0), 1)
    }
}

struct AccountInfo: Decodable {
    let auth: Bool
    let status: String
    let expiry: Date?
    let maxConnections: String

    enum Root: String, CodingKey { case user_info }
    enum Keys: String, CodingKey { case auth, status, exp_date, max_connections }

    init(from decoder: Decoder) throws {
        let r = try decoder.container(keyedBy: Root.self)
        let c = try r.nestedContainer(keyedBy: Keys.self, forKey: .user_info)
        auth = c.flex(.auth) == "1"
        status = c.str(.status)
        maxConnections = c.flex(.max_connections)
        if let t = Double(c.flex(.exp_date)) { expiry = Date(timeIntervalSince1970: t) } else { expiry = nil }
    }
}
