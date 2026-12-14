import Foundation
import AVFoundation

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

    let player = AVPlayer()
    private var previous: Channel?
    private var epgInFlight: Set<String> = []

    static let allId = "__all"
    static let favId = "__fav"

    init(api: XtreamAPI) {
        self.api = api
        player.automaticallyWaitsToMinimizeStalling = true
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
        let item = AVPlayerItem(url: api.liveURL(ch))
        item.preferredForwardBufferDuration = 4
        player.replaceCurrentItem(with: item)
        player.play()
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
        player.pause()
        player.replaceCurrentItem(with: nil)
        current = nil
    }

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

struct CachedLive: Codable {
    let categories: [Category]
    let channels: [Channel]
}
