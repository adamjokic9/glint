import Foundation

enum XtreamError: LocalizedError {
    case badServer, unauthorized, http(Int), decoding

    var errorDescription: String? {
        switch self {
        case .badServer: return "That server address doesn't look right. Include http:// and the port, e.g. http://example.com:8080"
        case .unauthorized: return "The server rejected that username or password."
        case .http(let code): return "The server answered with an error (\(code))."
        case .decoding: return "The server sent something unexpected."
        }
    }
}

struct XtreamAPI {
    let credentials: Credentials
    private let base: URL

    private static let session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 20
        cfg.httpMaximumConnectionsPerHost = 6
        cfg.requestCachePolicy = .reloadIgnoringLocalCacheData
        return URLSession(configuration: cfg)
    }()

    init(credentials: Credentials) throws {
        var server = credentials.server.trimmingCharacters(in: .whitespacesAndNewlines)
        if !server.lowercased().hasPrefix("http") { server = "http://" + server }
        while server.hasSuffix("/") { server.removeLast() }
        // People often paste a full player_api.php or get.php link; keep only scheme://host:port.
        guard var comps = URLComponents(string: server), comps.host != nil else { throw XtreamError.badServer }
        comps.path = ""; comps.query = nil
        guard let url = comps.url else { throw XtreamError.badServer }
        self.base = url
        var c = credentials
        c.server = url.absoluteString
        c.username = c.username.trimmingCharacters(in: .whitespaces)
        c.password = c.password.trimmingCharacters(in: .whitespaces)
        self.credentials = c
    }

    // MARK: Requests

    private func apiURL(_ params: [String: String]) -> URL {
        var comps = URLComponents(url: base.appendingPathComponent("player_api.php"), resolvingAgainstBaseURL: false)!
        var items = [URLQueryItem(name: "username", value: credentials.username),
                     URLQueryItem(name: "password", value: credentials.password)]
        items += params.sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) }
        comps.queryItems = items
        return comps.url!
    }

    private func fetch<T: Decodable>(_ params: [String: String], as: T.Type) async throws -> T {
        var req = URLRequest(url: apiURL(params))
        req.setValue("AdamTV/1.0", forHTTPHeaderField: "User-Agent")
        let (data, resp) = try await Self.session.data(for: req)
        if let http = resp as? HTTPURLResponse {
            if http.statusCode == 401 || http.statusCode == 403 { throw XtreamError.unauthorized }
            if !(200..<300).contains(http.statusCode) { throw XtreamError.http(http.statusCode) }
        }
        do { return try JSONDecoder().decode(T.self, from: data) }
        catch {
            // Empty results sometimes come back as {} or "" instead of [].
            if T.self is ExpressibleByArrayLiteral.Type, let empty = try? JSONDecoder().decode(T.self, from: Data("[]".utf8)) {
                return empty
            }
            throw XtreamError.decoding
        }
    }

    /// Lenient list decode: skips individual bad rows instead of failing the whole list.
    private func list<T: Decodable & Identifiable>(_ params: [String: String], as: T.Type) async throws -> [T] {
        let rows = try await fetch(params, as: [Lenient<T>].self)
        // Some panels list the same item twice; the lists need unique ids.
        var seen = Set<T.ID>(minimumCapacity: rows.count)
        return rows.compactMap(\.value).filter { seen.insert($0.id).inserted }
    }

    /// Round-trip time to the provider's API, in milliseconds.
    func ping() async -> Double? {
        var req = URLRequest(url: apiURL([:]))
        req.timeoutInterval = 8
        req.httpMethod = "GET"
        let start = Date()
        guard let (_, resp) = try? await Self.session.data(for: req),
              (resp as? HTTPURLResponse)?.statusCode ?? 0 < 400 else { return nil }
        return Date().timeIntervalSince(start) * 1000
    }

    /// How long a channel takes to start sending video (follows redirects to the edge server), in ms.
    /// Opens the stream just long enough to get the first bytes, then closes it.
    func probe(_ ch: Channel) async -> Double? {
        var req = URLRequest(url: liveURL(ch))
        req.timeoutInterval = 8
        req.setValue("AdamTV/1.0", forHTTPHeaderField: "User-Agent")
        let start = Date()
        do {
            let (bytes, resp) = try await Self.session.bytes(for: req)
            guard (resp as? HTTPURLResponse)?.statusCode ?? 0 < 400 else { bytes.task.cancel(); return nil }
            var it = bytes.makeAsyncIterator()
            _ = try await it.next()
            let ms = Date().timeIntervalSince(start) * 1000
            bytes.task.cancel()
            return ms
        } catch { return nil }
    }

    func login() async throws -> AccountInfo {
        let info = try await fetch([:], as: AccountInfo.self)
        guard info.auth else { throw XtreamError.unauthorized }
        return info
    }

    func liveCategories() async throws -> [Category] { try await list(["action": "get_live_categories"], as: Category.self) }
    func liveStreams() async throws -> [Channel] { try await list(["action": "get_live_streams"], as: Channel.self) }
    func vodCategories() async throws -> [Category] { try await list(["action": "get_vod_categories"], as: Category.self) }
    func vodStreams() async throws -> [Movie] { try await list(["action": "get_vod_streams"], as: Movie.self) }
    func seriesCategories() async throws -> [Category] { try await list(["action": "get_series_categories"], as: Category.self) }
    func series() async throws -> [Series] { try await list(["action": "get_series"], as: Series.self) }

    func seriesInfo(_ id: String) async throws -> SeriesInfo {
        try await fetch(["action": "get_series_info", "series_id": id], as: SeriesInfo.self)
    }

    /// A movie's details. Only the backdrop and genre are read (same "info" block as series).
    func vodInfo(_ id: String) async throws -> SeriesInfo {
        try await fetch(["action": "get_vod_info", "vod_id": id], as: SeriesInfo.self)
    }

    func shortEPG(_ streamId: String, limit: Int = 4) async throws -> [Programme] {
        struct Wrap: Decodable { let epg_listings: [Lenient<Programme>]? }
        let w = try await fetch(["action": "get_short_epg", "stream_id": streamId, "limit": String(limit)], as: Wrap.self)
        return (w.epg_listings ?? []).compactMap(\.value).filter { $0.end > Date() }.sorted { $0.start < $1.start }
    }

    /// Full schedule for one channel (used by the TV guide).
    func fullEPG(_ streamId: String) async throws -> [Programme] {
        struct Wrap: Decodable { let epg_listings: [Lenient<Programme>]? }
        let w = try await fetch(["action": "get_simple_data_table", "stream_id": streamId], as: Wrap.self)
        return (w.epg_listings ?? []).compactMap(\.value).sorted { $0.start < $1.start }
    }

    // MARK: Stream URLs

    /// One part of a path: a "/" in a password must not start a new part.
    private static let pathPart = CharacterSet.urlPathAllowed.subtracting(CharacterSet(charactersIn: "/"))

    func streamURL(_ kind: String, _ id: String, _ ext: String) -> URL {
        let u = credentials.username.addingPercentEncoding(withAllowedCharacters: Self.pathPart) ?? credentials.username
        let p = credentials.password.addingPercentEncoding(withAllowedCharacters: Self.pathPart) ?? credentials.password
        return URL(string: "\(base.absoluteString)/\(kind)/\(u)/\(p)/\(id).\(ext)")!
    }

    /// MPEG-TS is the format every Xtream panel serves for live; mpv plays it directly.
    func liveURL(_ ch: Channel) -> URL {
        let f = UserDefaults.standard.string(forKey: "streamFormat") ?? "ts"
        return streamURL("live", ch.id, f == "m3u8" ? "m3u8" : "ts")
    }
    func movieURL(_ m: Movie) -> URL { streamURL("movie", m.id, m.container) }
    func episodeURL(_ e: Episode) -> URL { streamURL("series", e.id, e.container) }
}

struct Lenient<T: Decodable>: Decodable {
    let value: T?
    init(from decoder: Decoder) throws { value = try? T(from: decoder) }
}
