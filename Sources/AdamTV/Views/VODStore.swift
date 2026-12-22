import Foundation

/// The Movies or Series list for one playlist. It lives as long as the main window, so going to another
/// tab and back doesn't download the list again, and the group, search and sorted list are kept.
@MainActor
final class VODStore<Item: VODTitle>: ObservableObject {
    /// "vod" or "series", as used by the saved lists, hidden groups and charts.
    let kind: String
    @Published private(set) var categories: [Category] = []
    @Published private(set) var items: [Item] = []
    /// `items` as the grid shows them: one group, searched and sorted.
    @Published private(set) var shown: [Item] = []
    /// Titles per group, for the sidebar.
    @Published private(set) var counts: [String: Int] = [:]
    @Published private(set) var trendingRows: [TrendingMatch<Item>] = []
    @Published private(set) var error: String?
    @Published var category = ""
    @Published var search = ""
    /// Goes up when `items` is replaced: comparing this is instant, comparing the lists isn't.
    private(set) var version = 0

    private let cacheKey: String
    private let fetch: @Sendable () async throws -> ([Category], [Item])
    private var loadedUpdate: Int?
    private var index: (version: Int, blocked: Set<String>, titles: TitleMatch.Index<Item>)?
    /// What `trendingRows` were matched from, so opening the tab after the background match doesn't redo it.
    private var matchedFor: TrendingKey?
    /// The download in progress, shared by the background prefetch and the tab.
    private var loading: (update: Int, task: Task<Void, Never>)?

    init(kind: String, api: XtreamAPI, fetch: @escaping @Sendable () async throws -> ([Category], [Item])) {
        self.kind = kind
        self.fetch = fetch
        cacheKey = kind + "-" + api.credentials.username + "-" + api.credentials.server
    }

    /// From disk first, then from the server: once per run, and again after each playlist update.
    func load(update: Int) async {
        guard loadedUpdate != update else { return }
        if let l = loading, l.update == update { await l.task.value; return }
        let t = Task { await loadNow(update: update) }
        loading = (update, t)
        await t.value
        if loading?.update == update { loading = nil }
    }

    private func loadNow(update: Int) async {
        if items.isEmpty, let c = await DiskCache.shared.read(cacheKey, as: CachedTitles<Item>.self) { set(c.categories, c.items) }
        error = nil
        do {
            let (newCats, new) = try await fetch()
            // As for channels: an empty answer never replaces a list that was fine.
            if new.isEmpty && !items.isEmpty { throw XtreamError.decoding }
            let cats = newCats.isEmpty ? categories : newCats
            loadedUpdate = update
            let (old, oldCats) = (items, categories)
            guard await Task.detached(operation: { old != new || oldCats != cats }).value else { return }
            set(cats, new)
            await DiskCache.shared.write(cacheKey, CachedTitles(categories: cats, items: new))
        } catch {
            // Leaving the tab mid-download isn't an error; it starts again next time.
            if items.isEmpty && !Task.isCancelled { self.error = error.localizedDescription }
        }
    }

    private func set(_ cats: [Category], _ new: [Item]) {
        categories = cats
        items = new
        counts = new.reduce(into: [:]) { $0[$1.categoryId, default: 0] += 1 }
        version += 1
    }

    /// Works the grid's list out in the background. Doing it on every redraw (each poster the mouse
    /// crossed caused one) is what made big playlists stutter.
    func show(_ f: VODFilter) async {
        let all = items
        let list = await Task.detached(priority: .userInitiated) {
            let found = all.filter {
                (f.category.isEmpty ? !f.blocked.contains($0.categoryId) : $0.categoryId == f.category) &&
                (f.search.isEmpty || $0.name.localizedCaseInsensitiveContains(f.search))
            }
            return (VODSort(rawValue: f.sort) ?? .provider).apply(found)
        }.value
        if !Task.isCancelled { shown = list }
    }

    /// The enabled charts matched against the playlist, off the main thread.
    func matchTrending(_ charts: [String: [TMDBTitle]], blocked: Set<String>) async {
        let s = AppSettings.shared
        guard s.showTrending, !items.isEmpty else { trendingRows = []; matchedFor = nil; return }
        let key = TrendingKey(version: version, charts: charts, blocked: blocked, on: true, services: s.trendingServices)
        if key == matchedFor { return }
        let rows = Trending.enabledLists().map { (Trending.listTitle($0, region: s.trendingRegion), charts[kind + ":" + $0] ?? []) }
        guard rows.contains(where: { !$0.1.isEmpty }) else { trendingRows = []; return }
        // Cleaning up every title is the slow part, so it's done once per list and reused for each chart.
        let titles: TitleMatch.Index<Item>
        if let i = index, i.version == version, i.blocked == blocked { titles = i.titles } else {
            let (all, v) = (items, version)
            titles = await Task.detached(priority: .utility) { TitleMatch.Index(all, blocked: blocked) }.value
            if v == version { index = (v, blocked, titles) }
        }
        let matched = await Task.detached(priority: .utility) {
            rows.map { TrendingMatch(title: $0.0, items: titles.match($0.1, limit: 40)) }
        }.value
        if !Task.isCancelled { trendingRows = matched; matchedFor = key }
    }

    /// Loads the list and today's charts and matches them in the background when the app opens,
    /// so the tab shows its Trending rows straight away.
    func prefetchTrending(update: Int) async {
        let s = AppSettings.shared
        guard s.showTrending, Trending.hasKey else { return }
        await load(update: update)
        await Trending.shared.ensure(kind)
        await matchTrending(Trending.shared.charts, blocked: s.blocked(kind, categories))
    }
}

/// What decides which titles the grid shows.
struct VODFilter: Equatable, Sendable {
    let version: Int, category: String, search: String, sort: String, blocked: Set<String>
}

struct CachedTitles<Item: Codable>: Codable { let categories: [Category]; let items: [Item] }
