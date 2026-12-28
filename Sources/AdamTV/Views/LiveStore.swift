import Foundation
import Combine

@MainActor
final class LiveStore: ObservableObject {
    let api: XtreamAPI
    @Published var categories: [Category] = []
    @Published var channels: [Channel] = [] { didSet { channelsVersion &+= 1 } }
    /// Bumped whenever the channel list is replaced, so cached lists know they're stale.
    private var channelsVersion = 0
    @Published var selectedCategory: String = LiveStore.allId
    @Published var search = ""
    /// Channels to open together in Multiview (from Sports).
    @Published var pendingMulti: [Channel]?
    /// A short message shown over the player ("… isn't streaming. Trying …").
    @Published var notice: String?
    private var gameWatch: Task<Void, Never>?
    @Published var current: Channel?
    @Published var nowNext: [String: [Programme]] = [:]
    /// Programmes per guide row. Each row watches only its own, so a schedule arriving redraws that
    /// row alone, not the whole guide.
    private var schedules: [String: GuideSchedule] = [:]
    /// Goes up when guide data should be fetched again; the rows on screen reload on it.
    @Published private(set) var epgVersion = 0
    /// Goes up with each playlist update, so Movies and Series fetch their lists again too.
    @Published private(set) var playlistUpdate = 0
    @Published var playlistUpdating = false
    /// Live video fills the whole screen (menu, groups and list hidden; window in macOS full screen).
    @Published var fullScreen = false
    @Published var epgUpdating = false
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
        // Guide data is fetched fresh as channels come into view, so a new launch starts up to date.
        AppSettings.shared.lastEPGUpdate = Date()
        if let data = UserDefaults.standard.data(forKey: "quality"),
           let q = try? JSONDecoder().decode([String: StreamStats].self, from: data) { quality = q }
        // Remember what each channel actually delivers once playback settles.
        player.$stats
            .removeDuplicates { $0.height == $1.height && $0.fps.rounded() == $1.fps.rounded() && $0.videoCodec == $1.videoCodec }
            .debounce(for: .seconds(4), scheduler: RunLoop.main)
            .sink { [weak self] st in
                guard let self, st.hasVideo, let ch = self.current, self.quality[ch.id]?.short != st.short else { return }
                self.quality[ch.id] = st
                if let data = try? JSONEncoder().encode(self.quality) {
                    UserDefaults.standard.set(data, forKey: "quality")
                }
            }
            .store(in: &bag)
    }

    private var cacheKey: String { "live-" + api.credentials.username + "-" + api.credentials.server }

    /// Loads lists: instantly from disk, then from the server (unless "Update on startup" is off).
    func load(force: Bool = false) async {
        let hadCache: Bool
        if channels.isEmpty, let cached = await DiskCache.shared.read(cacheKey, as: CachedLive.self) {
            categories = cached.categories
            channels = cached.channels
        }
        hadCache = !channels.isEmpty
        if force || !hadCache || AppSettings.shared.refreshOnStart {
            loading = channels.isEmpty
            do {
                async let cats = api.liveCategories()
                async let chans = api.liveStreams()
                let (newCats, s) = try await (cats, chans)
                // A server having trouble can answer with an error page or an empty list: keep what we have.
                if s.isEmpty && !channels.isEmpty { throw XtreamError.decoding }
                let c = newCats.isEmpty ? categories : newCats
                // Usually nothing changed since the last start: then don't redraw the guide or write the file again.
                let (oldCats, old) = (categories, channels)
                if await Task.detached(operation: { oldCats != c || old != s }).value {
                    categories = c
                    channels = s
                    await DiskCache.shared.write(cacheKey, CachedLive(categories: c, channels: s))
                }
                AppSettings.shared.lastPlaylistUpdate = Date()
                error = nil
            } catch {
                if channels.isEmpty { self.error = error.localizedDescription }
            }
            loading = false
        }
        autoplayIfWanted()
    }

    private var didAutoplay = false
    private func autoplayIfWanted() {
        guard !didAutoplay, current == nil, AppSettings.shared.autoplayLast,
              let last = UserDefaults.standard.string(forKey: "lastChannel"),
              let ch = channels.first(where: { $0.id == last }) else { return }
        didAutoplay = true
        play(ch)
    }

    /// Categories in the user's order, without hidden ones.
    var visibleCategories: [Category] {
        let st = AppSettings.shared
        return st.ordered(categories).filter { !st.isHidden("live:" + $0.id) }
    }

    func isLocked(_ c: Category) -> Bool { AppSettings.shared.isLocked("live:" + c.id, name: c.name) }

    /// Category ids whose channels shouldn't appear anywhere right now (hidden or PIN-locked).
    var blockedCategoryIds: Set<String> {
        let st = AppSettings.shared
        return Set(categories.filter { st.isHidden("live:" + $0.id) || isLocked($0) }.map(\.id))
    }

    /// The last list `visible` built and what it was built from. Views ask for the list on every
    /// redraw (each guide row that loads its schedule causes one), and filtering and sorting a big
    /// playlist each time made scrolling the guide stutter.
    private struct VisibleKey: Equatable {
        let version: Int, category: String, search: String, sort: String
        let favorites: Set<String>?, blocked: Set<String>
    }
    private var visibleCache: (key: VisibleKey, list: [Channel])?
    private var countsCache: (version: Int, counts: [String: Int])?
    private var namesCache: (version: Int, names: [String])?
    private var byIdCache: (version: Int, channels: [String: Channel])?

    /// A channel by id, without searching the whole playlist.
    func channel(_ id: String) -> Channel? {
        if let c = byIdCache, c.version == channelsVersion { return c.channels[id] }
        let map = Dictionary(channels.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        byIdCache = (channelsVersion, map)
        return map[id]
    }

    /// Every channel's name without spaces and punctuation, in `channels` order; made on the first search.
    private var compactNames: [String] {
        if let c = namesCache, c.version == channelsVersion { return c.names }
        let names = channels.map { Self.compact($0.name) }
        namesCache = (channelsVersion, names)
        return names
    }

    /// Channels per group, for the sidebar.
    var categoryCounts: [String: Int] {
        if let c = countsCache, c.version == channelsVersion { return c.counts }
        let counts = channels.reduce(into: [String: Int]()) { $0[$1.categoryId, default: 0] += 1 }
        countsCache = (channelsVersion, counts)
        return counts
    }

    func visible(favorites: Set<String>) -> [Channel] {
        let blocked = blockedCategoryIds
        let key = VisibleKey(version: channelsVersion, category: selectedCategory, search: search,
                             sort: AppSettings.shared.channelSort,
                             favorites: selectedCategory == Self.favId ? favorites : nil, blocked: blocked)
        if let c = visibleCache, c.key == key { return c.list }
        let list = buildVisible(favorites: favorites, blocked: blocked)
        visibleCache = (key, list)
        return list
    }

    private func buildVisible(favorites: Set<String>, blocked: Set<String>) -> [Channel] {
        var source = channels
        let q = search.trimmingCharacters(in: .whitespaces)
        if !q.isEmpty {
            // Also match with spaces and punctuation ignored, so "ESPN2" finds "ESPN 2".
            let cq = Self.compact(q)
            source = zip(channels, compactNames)
                .filter { ch, name in (!cq.isEmpty && name.contains(cq)) || ch.name.localizedCaseInsensitiveContains(q) }.map(\.0)
        }
        var list: [Channel]
        switch selectedCategory {
        case Self.allId: list = blocked.isEmpty ? source : source.filter { !blocked.contains($0.categoryId) }
        case Self.favId:
            // Favorites in a group behind the PIN stay behind it too.
            let locked = Set(categories.filter { isLocked($0) }.map(\.id))
            list = source.filter { favorites.contains($0.id) && !locked.contains($0.categoryId) }
        default: list = source.filter { $0.categoryId == selectedCategory }
        }
        switch AppSettings.shared.channelSort {
        case "name": list.sort { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
        case "number": list.sort { (Int($0.num) ?? .max) < (Int($1.num) ?? .max) }
        default: break
        }
        return list
    }

    nonisolated static func compact(_ s: String) -> String {
        String(s.lowercased().unicodeScalars.filter { CharacterSet.alphanumerics.contains($0) }.map(Character.init))
    }

    func play(_ ch: Channel) {
        guard ch.id != current?.id else { return }
        UserDefaults.standard.set(ch.id, forKey: "lastChannel")
        if ExternalPlayer.openIfPreferred(api.liveURL(ch)) { return }
        previous = current
        current = ch
        player.load(api.liveURL(ch), live: true, canRewind: true)
        loadEPG(ch)
    }

    /// Watch from Sports: plays the channel, and if it hasn't started after 15 seconds tries the
    /// next matching channel, and so on.
    func playGame(_ ch: Channel, backups: [Channel]) {
        gameWatch?.cancel()
        play(ch)
        guard !backups.isEmpty else { return }
        gameWatch = Task { [weak self] in
            try? await Task.sleep(for: .seconds(15))
            guard let self, !Task.isCancelled, self.current?.id == ch.id else { return }
            if self.player.playing && self.player.error == nil { return }
            let next = backups[0]
            self.notice = "\(ch.name) isn't streaming. Trying \(next.name)…"
            self.playGame(next, backups: Array(backups.dropFirst()))
        }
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
    /// Live TV and the Guide both show the live player. The stream stops only when neither is on screen.
    private var viewers = 0
    private var suspended = false

    func attachViewer() {
        viewers += 1
        if suspended, let ch = current { suspended = false; player.load(api.liveURL(ch), live: true, canRewind: true) }
    }

    func detachViewer() {
        viewers = max(viewers - 1, 0)
        // Let the next screen attach first (appear/disappear order isn't guaranteed).
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(50))
            if viewers == 0, current != nil, !suspended { suspended = true; player.stop() }
        }
    }

    /// Updates the playlist from the server now (Settings button and the automatic schedule).
    func updatePlaylist() async {
        guard !playlistUpdating else { return }
        playlistUpdating = true
        await load(force: true)
        playlistUpdate += 1
        playlistUpdating = false
    }

    /// Fetches guide data again (automatic update, Settings button, time-shift change). The rows on screen
    /// reload now, keeping what they show until the new data arrives; the rest when they're next shown.
    /// (Every row ever scrolled past used to be downloaded again, often thousands.)
    func refreshEPG() async {
        guard !epgUpdating else { return }
        epgUpdating = true
        defer { epgUpdating = false }
        schedules.values.forEach { $0.stale = true }
        staleEPG = Set(nowNext.keys)
        epgVersion += 1
        if let ch = current { await fetchEPG(ch) }
        AppSettings.shared.lastEPGUpdate = Date()
    }

    /// Channels whose now/next should be fetched again next time it's shown.
    private var staleEPG: Set<String> = []
    private var scheduleInFlight: Set<String> = []

    func schedule(_ id: String) -> GuideSchedule {
        if let s = schedules[id] { return s }
        let s = GuideSchedule()
        schedules[id] = s
        return s
    }

    /// Loads what a guide row needs to show `from`..`to`. Waits a moment first: rows that scroll past
    /// quickly are cancelled before they send anything, so fast scrolling doesn't fire dozens of downloads.
    /// The next 12 programmes (a few KB) usually cover the window; the full schedule (often a week, 50 to
    /// 200 KB) is only fetched when they don't.
    func loadSchedule(_ ch: Channel, from: Date, to: Date) async {
        let row = schedule(ch.id)
        guard row.needs(from, to) else { return }
        try? await Task.sleep(for: .milliseconds(250))
        guard !Task.isCancelled, !scheduleInFlight.contains(ch.id), row.needs(from, to) else { return }
        scheduleInFlight.insert(ch.id)
        defer { scheduleInFlight.remove(ch.id) }
        let version = epgVersion
        var list: [Programme]?
        var full = false
        if row.stale || (row.programmes ?? []).isEmpty, from >= Date().addingTimeInterval(-3600) {
            list = try? await api.shortEPG(ch.id, limit: 12)
        }
        if !GuideSchedule.covers(list ?? [], from, to), !Task.isCancelled, let all = try? await api.fullEPG(ch.id) {
            full = true
            if !all.isEmpty { list = all }
        }
        // A row that scrolled away mid-download, or a server that didn't answer: keep what's there and
        // try again next time the row is shown.
        guard !Task.isCancelled else { return }
        if list != nil || full {
            row.stale = version != epgVersion
            row.full = full
            row.programmes = list ?? []
        } else if row.programmes == nil { row.programmes = [] }
    }

    func loadEPG(_ ch: Channel) {
        if !staleEPG.contains(ch.id), let last = nowNext[ch.id]?.first, last.end > Date() { return }
        Task { await fetchEPG(ch) }
    }

    private func fetchEPG(_ ch: Channel) async {
        guard epgInFlight.insert(ch.id).inserted else { return }
        defer { epgInFlight.remove(ch.id) }
        guard let list = try? await api.shortEPG(ch.id, limit: 4) else { return }
        nowNext[ch.id] = list
        staleEPG.remove(ch.id)
    }

    /// What's on now and after, without programmes that have ended since the guide was fetched.
    func upcoming(_ id: String?) -> [Programme] {
        guard let id, let list = nowNext[id] else { return [] }
        let now = Date()
        return list.filter { $0.end > now }
    }
}

/// One guide row's programmes (nil = not loaded yet).
@MainActor
final class GuideSchedule: ObservableObject {
    @Published fileprivate(set) var programmes: [Programme]?
    /// The provider's whole schedule is in, so there's nothing more to ask for.
    fileprivate var full = false
    fileprivate var stale = false

    fileprivate func needs(_ from: Date, _ to: Date) -> Bool {
        guard let programmes, !stale else { return true }
        return !full && !Self.covers(programmes, from, to)
    }

    /// True when `list` has programmes from `from` (or now, whichever is later) through `to`.
    static func covers(_ list: [Programme], _ from: Date, _ to: Date) -> Bool {
        guard let first = list.first, let last = list.last else { return false }
        return first.start <= max(from, Date()) && last.end >= to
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
