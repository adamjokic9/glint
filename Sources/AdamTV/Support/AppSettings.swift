import Foundation
import SwiftUI
import CryptoKit
import AppKit

/// Every user preference, saved in UserDefaults. Views observe `AppSettings.shared`;
/// the player and stores read it when they start a stream.
@MainActor
final class AppSettings: ObservableObject {
    static let shared = AppSettings()
    private let d = UserDefaults.standard

    // MARK: General
    @Published var startupScreen: String { didSet { d.set(startupScreen, forKey: "startupScreen") } }
    @Published var autoplayLast: Bool { didSet { d.set(autoplayLast, forKey: "autoplayLast") } }
    @Published var refreshOnStart: Bool { didSet { d.set(refreshOnStart, forKey: "refreshOnStart") } }
    /// Automatic updates while the app is open, in minutes (0 = never).
    @Published var playlistRefreshMinutes: Int { didSet { d.set(playlistRefreshMinutes, forKey: "playlistRefreshMinutes") } }
    @Published var epgRefreshMinutes: Int { didSet { d.set(epgRefreshMinutes, forKey: "epgRefreshMinutes") } }
    @Published var lastPlaylistUpdate: Date? { didSet { d.set(lastPlaylistUpdate, forKey: "lastPlaylistUpdate") } }
    @Published var lastEPGUpdate: Date? { didSet { d.set(lastEPGUpdate, forKey: "lastEPGUpdate") } }
    @Published var timeFormat: String { didSet { d.set(timeFormat, forKey: "timeFormat"); Fmt.reset() } }
    @Published var autoUpdateCheck: Bool { didSet { d.set(autoUpdateCheck, forKey: "autoUpdateCheck") } }
    /// The main menu shrinks to icons while you're in the groups or content; hover it to open it again.
    @Published var collapseSidebars: Bool { didSet { d.set(collapseSidebars, forKey: "collapseSidebars") } }

    // MARK: Appearance
    /// Current colours; setting it saves them and redraws the app.
    @Published var palette: Palette = Palette.current {
        didSet {
            Palette.current = palette
            d.set(palette.background, forKey: "themeBackground")
            d.set(palette.highlight1, forKey: "themeHighlight1")
            d.set(palette.highlight2, forKey: "themeHighlight2")
            d.set(palette.text, forKey: "themeText")
        }
    }

    // MARK: Live TV
    @Published var streamFormat: String { didSet { d.set(streamFormat, forKey: "streamFormat") } }
    @Published var channelSort: String { didSet { d.set(channelSort, forKey: "channelSort") } }
    @Published var showNumbers: Bool { didSet { d.set(showNumbers, forKey: "showNumbers") } }
    @Published var showLogos: Bool { didSet { d.set(showLogos, forKey: "showLogos") } }
    @Published var showProgress: Bool { didSet { d.set(showProgress, forKey: "showProgress") } }
    @Published var showBadges: Bool { didSet { d.set(showBadges, forKey: "showBadges") } }
    @Published var zapDelay: Int { didSet { d.set(zapDelay, forKey: "zapDelay") } }
    @Published var vodSort: String { didSet { d.set(vodSort, forKey: "vodSort") } }
    @Published var seriesSort: String { didSet { d.set(seriesSort, forKey: "seriesSort") } }
    /// "live:12", "vod:7", "series:3"
    @Published var hiddenCategories: Set<String> { didSet { d.set(Array(hiddenCategories), forKey: "hiddenCategories") } }
    @Published var categoryOrder: [String] { didSet { d.set(categoryOrder, forKey: "categoryOrder") } }

    // MARK: Sports
    /// Leagues switched off in Settings > Sports: hidden and never downloaded.
    @Published var sportsOff: Set<String> { didSet { d.set(Array(sportsOff), forKey: "sportsOff") } }
    /// Sports alerts in any tab: "favorites" (your teams' kick-offs and close games), "all" (close games in every league), "off".
    @Published var sportsAlerts: String { didSet { d.set(sportsAlerts, forKey: "sportsAlerts") } }
    /// Optional personal TheSportsDB key (OHL, QMJHL); empty = the free key.
    @Published var sportsDBKey: String { didSet { d.set(sportsDBKey, forKey: "sportsDBKey") } }

    // MARK: Movies & Series
    /// "Trending in <country>" row at the top of Movies and Series. Needs the user's own TMDB key.
    @Published var showTrending: Bool { didSet { d.set(showTrending, forKey: "showTrending") } }
    @Published var tmdbKey: String { didSet { d.set(tmdbKey, forKey: "tmdbKey") } }
    @Published var trendingRegion: String { didSet { d.set(trendingRegion, forKey: "trendingRegion") } }
    /// Extra rows per streaming service: "netflix", "prime".
    @Published var trendingServices: Set<String> { didSet { d.set(Array(trendingServices), forKey: "trendingServices") } }
    /// Netflix-style preview above Movies/Series: hovering a poster plays its trailer (muted unless trailerSound).
    @Published var trailerPreviews: Bool { didSet { d.set(trailerPreviews, forKey: "trailerPreviews") } }
    @Published var trailerSound: Bool { didSet { d.set(trailerSound, forKey: "trailerSound") } }

    // MARK: Guide
    @Published var epgShiftHours: Double { didSet { d.set(epgShiftHours, forKey: "epgShiftHours") } }
    @Published var guideHours: Int { didSet { d.set(guideHours, forKey: "guideHours") } }

    // MARK: Player
    @Published var hardwareDecoding: Bool { didSet { d.set(hardwareDecoding, forKey: "hwdec") } }
    @Published var bufferSeconds: Int { didSet { d.set(bufferSeconds, forKey: "bufferSeconds") } }
    /// How much of the live channel being watched is kept for rewinding, in minutes (0 = off).
    @Published var rewindMinutes: Int { didSet { d.set(rewindMinutes, forKey: "rewindMinutes") } }
    @Published var deinterlace: String { didSet { d.set(deinterlace, forKey: "deinterlace") } }
    /// "fullscreen": switch a TV / external display to the video's refresh rate in full screen. "off".
    @Published var matchFrameRate: String { didSet { d.set(matchFrameRate, forKey: "matchFrameRate"); DisplayRefresh.shared.update() } }
    /// Multiview, full screen + small: where the small screen sits (0-2 top left/middle/right, 3-5 bottom).
    @Published var multiSmallSpot: Int { didSet { d.set(multiSmallSpot, forKey: "multiSmallSpot") } }
    @Published var aspect: String { didSet { d.set(aspect, forKey: "aspect") } }
    @Published var audioLanguage: String { didSet { d.set(audioLanguage, forKey: "audioLanguage") } }
    @Published var subtitleLanguage: String { didSet { d.set(subtitleLanguage, forKey: "subtitleLanguage") } }
    @Published var subtitlesOn: Bool { didSet { d.set(subtitlesOn, forKey: "subtitlesOn") } }
    @Published var defaultVolume: Double { didSet { d.set(defaultVolume, forKey: "defaultVolume") } }
    @Published var userAgent: String { didSet { d.set(userAgent, forKey: "userAgent") } }
    @Published var externalPlayer: String { didSet { d.set(externalPlayer, forKey: "externalPlayer") } }
    @Published var seekBack: Int { didSet { d.set(seekBack, forKey: "seekBack") } }
    @Published var seekForward: Int { didSet { d.set(seekForward, forKey: "seekForward") } }

    // MARK: Parental control
    @Published private(set) var pinHash: String { didSet { d.set(pinHash, forKey: "pinHash") } }
    @Published var lockedCategories: Set<String> { didSet { d.set(Array(lockedCategories), forKey: "lockedCategories") } }
    @Published var lockAdult: Bool { didSet { d.set(lockAdult, forKey: "lockAdult") } }
    /// Unlocked for this run of the app after entering the PIN once.
    @Published var unlocked = false

    private init() {
        d.register(defaults: [
            "startupScreen": "live", "autoplayLast": false, "refreshOnStart": true, "epgRefreshMinutes": 720,
            "timeFormat": "system", "streamFormat": "ts", "channelSort": "provider", "showNumbers": true,
            "showLogos": true, "showProgress": true, "showBadges": true, "zapDelay": 250,
            "epgShiftHours": 0.0, "guideHours": 2, "hwdec": true, "bufferSeconds": 10, "rewindMinutes": 30, "deinterlace": "auto", "matchFrameRate": "fullscreen", "multiSmallSpot": 4,
            "aspect": "auto", "audioLanguage": "", "subtitleLanguage": "", "subtitlesOn": false,
            "defaultVolume": 100.0, "userAgent": "", "externalPlayer": "builtin", "seekBack": 10,
            "seekForward": 30, "pinHash": "", "lockAdult": false, "autoUpdateCheck": true, "collapseSidebars": true, "vodSort": "provider", "seriesSort": "provider",
        ])
        startupScreen = d.string(forKey: "startupScreen")!
        autoplayLast = d.bool(forKey: "autoplayLast")
        refreshOnStart = d.bool(forKey: "refreshOnStart")
        // Older builds stored the playlist interval in hours.
        if d.object(forKey: "playlistRefreshMinutes") == nil { d.set(d.integer(forKey: "refreshHours") * 60, forKey: "playlistRefreshMinutes") }
        playlistRefreshMinutes = d.integer(forKey: "playlistRefreshMinutes")
        epgRefreshMinutes = d.integer(forKey: "epgRefreshMinutes")
        lastPlaylistUpdate = d.object(forKey: "lastPlaylistUpdate") as? Date
        lastEPGUpdate = d.object(forKey: "lastEPGUpdate") as? Date
        timeFormat = d.string(forKey: "timeFormat")!
        autoUpdateCheck = d.bool(forKey: "autoUpdateCheck")
        collapseSidebars = d.bool(forKey: "collapseSidebars")
        streamFormat = d.string(forKey: "streamFormat")!
        channelSort = d.string(forKey: "channelSort")!
        showNumbers = d.bool(forKey: "showNumbers")
        showLogos = d.bool(forKey: "showLogos")
        showProgress = d.bool(forKey: "showProgress")
        showBadges = d.bool(forKey: "showBadges")
        zapDelay = d.integer(forKey: "zapDelay")
        vodSort = d.string(forKey: "vodSort")!
        seriesSort = d.string(forKey: "seriesSort")!
        hiddenCategories = Set(d.stringArray(forKey: "hiddenCategories") ?? [])
        categoryOrder = d.stringArray(forKey: "categoryOrder") ?? []
        epgShiftHours = d.double(forKey: "epgShiftHours")
        guideHours = d.integer(forKey: "guideHours")
        hardwareDecoding = d.bool(forKey: "hwdec")
        bufferSeconds = d.integer(forKey: "bufferSeconds")
        rewindMinutes = d.integer(forKey: "rewindMinutes")
        deinterlace = d.string(forKey: "deinterlace")!
        matchFrameRate = d.string(forKey: "matchFrameRate")!
        multiSmallSpot = min(max(d.integer(forKey: "multiSmallSpot"), 0), 5)
        aspect = d.string(forKey: "aspect")!
        audioLanguage = d.string(forKey: "audioLanguage")!
        subtitleLanguage = d.string(forKey: "subtitleLanguage")!
        subtitlesOn = d.bool(forKey: "subtitlesOn")
        defaultVolume = d.double(forKey: "defaultVolume")
        userAgent = d.string(forKey: "userAgent")!
        externalPlayer = d.string(forKey: "externalPlayer")!
        seekBack = d.integer(forKey: "seekBack")
        seekForward = d.integer(forKey: "seekForward")
        pinHash = d.string(forKey: "pinHash")!
        lockedCategories = Set(d.stringArray(forKey: "lockedCategories") ?? [])
        lockAdult = d.bool(forKey: "lockAdult")
        sportsOff = Set(d.stringArray(forKey: "sportsOff") ?? [])
        sportsAlerts = d.string(forKey: "sportsAlerts") ?? "favorites"
        sportsDBKey = d.string(forKey: "sportsDBKey") ?? ""
        showTrending = d.object(forKey: "showTrending") as? Bool ?? true
        tmdbKey = d.string(forKey: "tmdbKey") ?? ""
        trendingRegion = d.string(forKey: "trendingRegion") ?? "CA"
        trendingServices = Set(d.stringArray(forKey: "trendingServices") ?? ["netflix", "prime"])
        trailerPreviews = d.object(forKey: "trailerPreviews") as? Bool ?? true
        trailerSound = d.bool(forKey: "trailerSound")
    }

    // MARK: Parental helpers

    var hasPIN: Bool { !pinHash.isEmpty }

    private static func hash(_ pin: String) -> String {
        SHA256.hash(data: Data(("adamtv:" + pin).utf8)).map { String(format: "%02x", $0) }.joined()
    }

    func setPIN(_ pin: String) { pinHash = pin.isEmpty ? "" : Self.hash(pin); unlocked = false }
    func check(_ pin: String) -> Bool { Self.hash(pin) == pinHash }

    static func looksAdult(_ name: String) -> Bool {
        name.range(of: #"(?i)\b(adult|xxx|18\+|porn)"#, options: .regularExpression) != nil
    }

    /// Category is behind the PIN right now.
    func isLocked(_ key: String, name: String) -> Bool {
        guard hasPIN, !unlocked else { return false }
        return lockedCategories.contains(key) || (lockAdult && Self.looksAdult(name))
    }

    func isHidden(_ key: String) -> Bool { hiddenCategories.contains(key) }

    // MARK: Category ordering (live, vod, series). Stored as "kind:id" keys in one list.

    func ordered(_ cats: [Category], kind: String = "live") -> [Category] {
        guard categoryOrder.contains(where: { $0.hasPrefix(kind + ":") }) else { return cats }
        let rank = Dictionary(categoryOrder.enumerated().map { ($1, $0) }, uniquingKeysWith: { a, _ in a })
        return cats.enumerated().sorted { a, b in
            let ra = rank[kind + ":" + a.element.id] ?? (100_000 + a.offset)
            let rb = rank[kind + ":" + b.element.id] ?? (100_000 + b.offset)
            return ra < rb
        }.map(\.element)
    }

    func hasCustomOrder(_ kind: String) -> Bool { categoryOrder.contains { $0.hasPrefix(kind + ":") } }

    /// Saves a new order for one kind, keeping the others.
    func setOrder(_ kind: String, ids: [String]) {
        categoryOrder = categoryOrder.filter { !$0.hasPrefix(kind + ":") } + ids.map { kind + ":" + $0 }
    }

    func resetOrder(_ kind: String) { categoryOrder = categoryOrder.filter { !$0.hasPrefix(kind + ":") } }

    /// Moves group `from` to where group `to` is (used by drag and drop in the sidebar).
    func moveCategory(_ kind: String, in cats: [Category], from: String, to: String) {
        var ids = ordered(cats, kind: kind).map(\.id)
        guard from != to, let f = ids.firstIndex(of: from), let t = ids.firstIndex(of: to) else { return }
        ids.move(fromOffsets: [f], toOffset: t > f ? t + 1 : t)
        setOrder(kind, ids: ids)
    }

    /// Moves a group up or down by `step` places, or to the top / bottom.
    func shiftCategory(_ kind: String, in cats: [Category], id: String, step: Int) {
        var ids = ordered(cats, kind: kind).map(\.id)
        guard let f = ids.firstIndex(of: id) else { return }
        let t = min(max(f + step, 0), ids.count - 1)
        guard t != f else { return }
        ids.remove(at: f); ids.insert(id, at: t)
        setOrder(kind, ids: ids)
    }

    func resetAll() {
        if let id = Bundle.main.bundleIdentifier {
            let keep = ["favorites", "history", "quality", "activeAccount"]
            let saved = keep.map { ($0, d.object(forKey: $0)) }
            d.removePersistentDomain(forName: id)
            for (k, v) in saved where v != nil { d.set(v, forKey: k) }
        }
        exit(0)
    }
}

/// Time formatting that follows the 12/24-hour setting.
enum Fmt {
    nonisolated(unsafe) private static var cached: DateFormatter?

    static func reset() { cached = nil }

    static func time(_ date: Date) -> String {
        if let f = cached { return f.string(from: date) }
        let f = DateFormatter()
        switch UserDefaults.standard.string(forKey: "timeFormat") {
        case "h12": f.dateFormat = "h:mm a"
        case "h24": f.dateFormat = "HH:mm"
        default: f.timeStyle = .short
        }
        cached = f
        return f.string(from: date)
    }
}

/// Opens a stream in VLC or IINA when the user prefers an external player.
enum ExternalPlayer {
    static let options: [(id: String, name: String, bundle: String)] = [
        ("vlc", "VLC", "org.videolan.vlc"),
        ("iina", "IINA", "com.colliderli.iina"),
    ]

    static func isInstalled(_ id: String) -> Bool {
        guard let b = options.first(where: { $0.id == id })?.bundle else { return false }
        return NSWorkspace.shared.urlForApplication(withBundleIdentifier: b) != nil
    }

    /// Returns true if the stream was handed to an external app.
    @MainActor
    static func openIfPreferred(_ url: URL) -> Bool {
        let pref = AppSettings.shared.externalPlayer
        guard pref != "builtin", let b = options.first(where: { $0.id == pref })?.bundle,
              let app = NSWorkspace.shared.urlForApplication(withBundleIdentifier: b) else { return false }
        NSWorkspace.shared.open([url], withApplicationAt: app, configuration: NSWorkspace.OpenConfiguration())
        return true
    }
}
