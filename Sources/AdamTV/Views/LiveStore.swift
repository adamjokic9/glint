import Foundation
import Combine

@MainActor
final class LiveStore: ObservableObject {
    let api: XtreamAPI
    @Published var categories: [Category] = []
    @Published var channels: [Channel] = []
    @Published var selectedCategory: String = LiveStore.allId
    @Published var search = ""
    @Published var current: Channel?
    @Published var nowNext: [String: [Programme]] = [:]
    @Published var loading = false
    @Published var error: String?

    let player = MPVPlayer()

    // Ping and quality
    @Published var serverPing: Double?
    @Published var probes: [String: Double] = [:]      // channel id -> ms (-1 = no response)
    @Published var quality: [String: StreamStats] = [:] // channel id -> last measured stream info
    @Published var scanning = false
    @Published var scanProgress = 0.0
    var maxConnections = 1
    private var probeDates: [String: Date] = [:]
    private var hoverTask: Task<Void, Never>?
    private var scanTask: Task<Void, Never>?
    private var bag = Set<AnyCancellable>()

    private var previous: Channel?
    private var epgInFlight: Set<String> = []

    static let allId = "__all"
    static let favId = "__fav"

    init(api: XtreamAPI) {
        self.api = api
        if let data = UserDefaults.standard.data(forKey: "quality"),
           let q = try? JSONDecoder().decode([String: StreamStats].self, from: data) { quality = q }
        // Remember what each channel actually delivers once playback settles.
        player.$stats
            .debounce(for: .seconds(4), scheduler: RunLoop.main)
            .sink { [weak self] st in
                guard let self, st.hasVideo, let ch = self.current else { return }
                self.quality[ch.id] = st
                if let data = try? JSONEncoder().encode(self.quality) {
                    UserDefaults.standard.set(data, forKey: "quality")
                }
            }
            .store(in: &bag)
    }

    private var cacheKey: String { "live-" + api.credentials.username + "-" + api.credentials.server }

    func load() async {
        // 1) Instant: last known lists from disk.
        if channels.isEmpty, let cached = await DiskCache.shared.read(cacheKey, as: CachedLive.self) {
            categories = cached.categories
            channels = cached.channels
        }
        // 2) Refresh from the server in the background.
        loading = channels.isEmpty
        do {
            async let cats = api.liveCategories()
            async let chans = api.liveStreams()
            let (c, s) = try await (cats, chans)
            categories = c
            channels = s
            await DiskCache.shared.write(cacheKey, CachedLive(categories: c, channels: s))
            error = nil
        } catch {
            if channels.isEmpty { self.error = error.localizedDescription }
        }
        loading = false
    }

    func visible(favorites: Set<String>) -> [Channel] {
        var list: [Channel]
        switch selectedCategory {
        case Self.allId: list = channels
        case Self.favId: list = channels.filter { favorites.contains($0.id) }
        default: list = channels.filter { $0.categoryId == selectedCategory }
        }
        let q = search.trimmingCharacters(in: .whitespaces)
        if !q.isEmpty { list = list.filter { $0.name.localizedCaseInsensitiveContains(q) } }
        return list
    }

    func play(_ ch: Channel) {
        guard ch.id != current?.id else { return }
        previous = current
        current = ch
        player.load(api.liveURL(ch))
        loadEPG(ch)
    }

    func step(_ delta: Int, in list: [Channel]) {
        guard !list.isEmpty else { return }
        let idx = list.firstIndex { $0.id == current?.id } ?? -delta
        let next = (idx + delta + list.count) % list.count
        play(list[next])
    }

    func lastChannel() { if let p = previous { play(p) } }

    func stop() {
        player.stop()
        current = nil
    }

    /// Leaving the Live TV screen stops the stream; coming back picks it up again.
    func suspend() { player.stop() }
    func resume() { if let ch = current { player.load(api.liveURL(ch)) } }

    func loadEPG(_ ch: Channel) {
        if let cached = nowNext[ch.id], let first = cached.first, first.end > Date() { return }
        guard !epgInFlight.contains(ch.id) else { return }
        epgInFlight.insert(ch.id)
        Task {
            let list = (try? await api.shortEPG(ch.id, limit: 4)) ?? []
            nowNext[ch.id] = list
            epgInFlight.remove(ch.id)
        }
    }

    func guide(for ch: Channel) async -> [Programme] {
        if let full = try? await api.fullEPG(ch.id), !full.isEmpty { return full }
        return (try? await api.shortEPG(ch.id, limit: 20)) ?? []
    }
}

extension LiveStore {
    /// Probing opens a second connection. Skip it when the account only allows one and something is playing.
    var canProbe: Bool { current == nil || maxConnections > 1 }

    func refreshPing() async {
        serverPing = await api.ping()
    }

    /// Hovering a channel measures its response time after a short pause.
    func hoverProbe(_ ch: Channel) {
        hoverTask?.cancel()
        guard !scanning, canProbe, !isFresh(ch.id) else { return }
        hoverTask = Task {
            try? await Task.sleep(for: .milliseconds(450))
            guard !Task.isCancelled else { return }
            await probe(ch)
        }
    }

    func endHover() { hoverTask?.cancel() }

    /// Checks every channel in the current list, one at a time (max 60).
    func scan(_ list: [Channel]) {
        guard canProbe else { return }
        scanTask?.cancel()
        let targets = Array(list.prefix(60))
        scanning = true; scanProgress = 0
        scanTask = Task {
            for (i, ch) in targets.enumerated() {
                if Task.isCancelled || !canProbe { break }
                await probe(ch)
                scanProgress = Double(i + 1) / Double(targets.count)
            }
            scanning = false
        }
    }

    func stopScan() { scanTask?.cancel(); scanning = false }

    private func isFresh(_ id: String) -> Bool {
        if let d = probeDates[id], Date().timeIntervalSince(d) < 120 { return true }
        return false
    }

    private func probe(_ ch: Channel) async {
        let ms = await api.probe(ch)
        probes[ch.id] = ms ?? -1
        probeDates[ch.id] = Date()
    }
}

struct CachedLive: Codable {
    let categories: [Category]
    let channels: [Channel]
}
