import Foundation

/// Favorite channels and resume positions, kept in UserDefaults (small, fast).
@MainActor
final class Library: ObservableObject {
    @Published private(set) var favorites: Set<String>
    @Published private(set) var history: [HistoryItem]
    private let defaults = UserDefaults.standard

    init() {
        favorites = Set(defaults.stringArray(forKey: "favorites") ?? [])
        if let data = defaults.data(forKey: "history"),
           let list = try? JSONDecoder().decode([HistoryItem].self, from: data) {
            history = list
        } else { history = [] }
    }

    // MARK: History

    /// Adds (or moves to the top) something that was just watched.
    func record(_ item: HistoryItem) {
        var item = item
        if let old = history.first(where: { $0.key == item.key }), item.position == 0 {
            item.position = old.position; item.duration = old.duration
        }
        history.removeAll { $0.key == item.key }
        item.date = Date()
        history.insert(item, at: 0)
        if history.count > 100 { history.removeLast(history.count - 100) }
        saveHistory()
    }

    func updateProgress(_ key: String, position: Double, duration: Double) {
        guard let i = history.firstIndex(where: { $0.key == key }) else { return }
        history[i].position = position
        history[i].duration = duration
        saveHistory()
    }

    func removeFromHistory(_ key: String) {
        history.removeAll { $0.key == key }
        defaults.removeObject(forKey: "resume." + key)
        saveHistory()
    }

    func clearHistory() {
        for h in history { defaults.removeObject(forKey: "resume." + h.key) }
        history = []
        saveHistory()
    }

    private func saveHistory() {
        if let data = try? JSONEncoder().encode(history) { defaults.set(data, forKey: "history") }
    }

    func isFavorite(_ id: String) -> Bool { favorites.contains(id) }

    func toggleFavorite(_ id: String) {
        if favorites.contains(id) { favorites.remove(id) } else { favorites.insert(id) }
        defaults.set(Array(favorites), forKey: "favorites")
    }

    func resumePosition(_ key: String) -> Double {
        defaults.double(forKey: "resume." + key)
    }

    func saveResume(_ key: String, seconds: Double, duration: Double) {
        updateProgress(key, position: seconds, duration: duration)
        // Forget the position once something is basically finished.
        if duration > 0, seconds / duration > 0.95 {
            defaults.removeObject(forKey: "resume." + key)
        } else if seconds > 10 {
            defaults.set(seconds, forKey: "resume." + key)
        }
    }
}

struct HistoryItem: Codable, Identifiable, Hashable {
    enum Kind: String, Codable { case live, movie, episode }

    var kind: Kind
    var streamId: String
    var ext: String
    var title: String
    var subtitle: String
    var image: String
    var position: Double = 0
    var duration: Double = 0
    var date = Date()
    /// For episodes: the series they belong to (used to show the series backdrop on Home).
    var seriesId: String? = nil

    var key: String {
        switch kind {
        case .live: return "live." + streamId
        case .movie: return "movie." + streamId
        case .episode: return "ep." + streamId
        }
    }
    var id: String { key }

    var progress: Double { duration > 0 ? min(position / duration, 1) : 0 }
    var inProgress: Bool { kind != .live && position > 10 && progress < 0.95 }

    init(kind: Kind, streamId: String, ext: String, title: String, subtitle: String, image: String, seriesId: String? = nil) {
        self.kind = kind; self.streamId = streamId; self.ext = ext
        self.title = title; self.subtitle = subtitle; self.image = image; self.seriesId = seriesId
    }

    /// An episode of the series with this name, cover and id.
    init(_ ep: Episode, series: String, cover: String, seriesId: String?) {
        self.init(kind: .episode, streamId: ep.id, ext: ep.container, title: series,
                  subtitle: "S\(ep.season) E\(ep.episodeNum) · \(ep.shortTitle)", image: cover, seriesId: seriesId)
    }
}

extension Library {
    /// Toggles a channel's favourite and returns a short confirmation to show.
    @discardableResult
    func toggleFavoriteWithMessage(_ ch: Channel) -> String {
        toggleFavorite(ch.id)
        return isFavorite(ch.id) ? "★ Added \(ch.name) to Favourites" : "Removed \(ch.name) from Favourites"
    }
}
