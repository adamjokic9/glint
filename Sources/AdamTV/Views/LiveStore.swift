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
    /// Full schedules shown in the TV guide, kept here so a guide update refreshes them in place.
    @Published var schedules: [String: [Programme]] = [:]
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
                let (c, s) = try await (cats, chans)
                categories = c
                channels = s
                await DiskCache.shared.write(cacheKey, CachedLive(categories: c, channels: s))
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

    /// Channels per group, for the sidebar.
    var categoryCounts: [String: Int] {
        if let c = countsCache, c.version == channelsVersion { return c.counts }
        let counts = Dictionary(grouping: channels, by: \.categoryId).mapValues(\.count)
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
        var list: [Channel]
        switch selectedCategory {
        case Self.allId: list = blocked.isEmpty ? channels : channels.filter { !blocked.contains($0.categoryId) }
        case Self.favId: list = channels.filter { favorites.contains($0.id) }
        default: list = channels.filter { $0.categoryId == selectedCategory }
        }
        let q = search.trimmingCharacters(in: .whitespaces)
        if !q.isEmpty {
            // Also match with spaces and punctuation ignored, so "ESPN2" finds "ESPN 2".
            let cq = Self.compact(q)
            list = list.filter { $0.name.localizedCaseInsensitiveContains(q) || (!cq.isEmpty && Self.compact($0.name).contains(cq)) }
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
        player.load(api.liveURL(ch))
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
        if suspended, let ch = current { suspended = false; player.load(api.liveURL(ch)) }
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
        playlistUpdating = false
    }

    /// Re-reads guide data (after a time-shift change, for example).
    func resetEPG() { Task { await refreshEPG() } }

    /// Downloads fresh guide data for every channel already shown, replacing it in place
    /// so lists and the guide never go blank while it updates.
    func refreshEPG() async {
        guard !epgUpdating else { return }
        epgUpdating = true
        defer { epgUpdating = false }
        let byId = Dictionary(channels.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        var short = Set(nowNext.keys)
        if let c = current { short.insert(c.id) }
        let full = Set(schedules.keys)
        let jobs: [(String, Bool)] = short.map { ($0, false) } + full.map { ($0, true) }
        var i = 0
        while i < jobs.count {
            let batch = jobs[i..<min(i + 6, jobs.count)]
            await withTaskGroup(of: (String, Bool, [Programme]?).self) { group in
                for (id, isFull) in batch {
                    guard let ch = byId[id] else { continue }
                    group.addTask { [api] in
                        if isFull {
                            if let f = try? await api.fullEPG(ch.id), !f.isEmpty { return (id, true, f) }
                            return (id, true, try? await api.shortEPG(ch.id, limit: 20))
                        }
                        return (id, false, try? await api.shortEPG(ch.id, limit: 4))
                    }
                }
                for await (id, isFull, list) in group {
                    guard let list else { continue }   // keep the old data if the server didn't answer
                    if isFull { schedules[id] = list } else { nowNext[id] = list }
                }
            }
            i += 6
        }
        AppSettings.shared.lastEPGUpdate = Date()
    }

    private var scheduleInFlight: Set<String> = []

    /// Full schedule for a guide row. Waits a moment first: rows that scroll past quickly are
    /// cancelled before they send anything, so fast scrolling doesn't fire dozens of downloads.
    func loadSchedule(_ ch: Channel) async {
        guard schedules[ch.id] == nil, !scheduleInFlight.contains(ch.id) else { return }
        try? await Task.sleep(for: .milliseconds(250))
        guard !Task.isCancelled, schedules[ch.id] == nil, !scheduleInFlight.contains(ch.id) else { return }
        scheduleInFlight.insert(ch.id)
        defer { scheduleInFlight.remove(ch.id) }
        let list = await guide(for: ch)
        // A row that scrolled away mid-download gets a cancelled (empty) answer: don't keep that,
        // or the row would stay blank until the next guide update.
        guard !Task.isCancelled else { return }
        schedules[ch.id] = list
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
