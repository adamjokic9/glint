import Foundation

/// Favorite channels and resume positions, kept in UserDefaults (small, fast).
@MainActor
final class Library: ObservableObject {
    @Published private(set) var favorites: Set<String>
    private let defaults = UserDefaults.standard

    init() {
        favorites = Set(defaults.stringArray(forKey: "favorites") ?? [])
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
        // Forget the position once something is basically finished.
        if duration > 0, seconds / duration > 0.95 {
            defaults.removeObject(forKey: "resume." + key)
        } else if seconds > 10 {
            defaults.set(seconds, forKey: "resume." + key)
        }
    }
}
