import AppKit
import SwiftUI

// MARK: Shared pieces

struct PosterCard: View {
    let title: String
    let image: String
    let subtitle: String
    var rank = 0          // position in Trending (0 = none)
    var onHover: ((Bool) -> Void)? = nil   // drives the trailer preview

    @State private var hover = false

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            RemoteImage(url: image, maxPixel: 360, contentMode: .fill)
                .frame(width: 150, height: 225)
                .clipShape(RoundedRectangle(cornerRadius: 14))
                .overlay(RoundedRectangle(cornerRadius: 14).stroke(hover ? AnyShapeStyle(Theme.gradient) : AnyShapeStyle(Theme.stroke), lineWidth: hover ? 2.5 : 1))
                .scaleEffect(hover ? 1.04 : 1)
                .shadow(color: hover ? Theme.violet.opacity(0.45) : .black.opacity(0.3), radius: hover ? 18 : 8, y: 8)
                .overlay(alignment: .topLeading) {
                    if rank > 0 {
                        Text("\(rank)").font(.system(size: 13, weight: .heavy)).foregroundStyle(.white)
                            .padding(.horizontal, 8).padding(.vertical, 2)
                            .background(Theme.gradient, in: RoundedRectangle(cornerRadius: 8))
                            .shadow(color: .black.opacity(0.4), radius: 4, y: 2)
                            .padding(8)
                    }
                }
            Text(title).lineLimit(2).font(.system(size: 12, weight: .medium)).frame(width: 150, alignment: .leading)
            if !subtitle.isEmpty { Text(subtitle).font(.caption2).foregroundStyle(Theme.textDim) }
        }
        .onHover { h in withAnimation(.easeOut(duration: 0.12)) { hover = h }; onHover?(h) }
    }
}

/// "2005 · ★ 7.8"
func meta(year: Int, rating: String) -> String {
    var parts: [String] = []
    if year > 0 { parts.append(String(year)) }
    if let r = Double(rating), r > 0 { parts.append("★ " + (r == r.rounded() ? String(Int(r)) : String(format: "%.1f", r))) }
    return parts.joined(separator: " · ")
}

/// "Trending in Canada" strip on top of the Movies and Series grids (All, no search).
struct TrendingRow<Item: Identifiable, Card: View>: View {
    let title: String
    let items: [Item]
    @ViewBuilder var card: (Item, Int) -> Card
    @EnvironmentObject var settings: AppSettings

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                Text(title).font(.system(size: 20, weight: .heavy)).tracking(-0.3)
                if !items.isEmpty {
                    Text("\(items.count) you can watch").font(.system(size: 12)).foregroundStyle(Theme.textDim)
                }
            }
            if items.isEmpty {
                Text(Trending.emptyMessage(region: settings.trendingRegion))
                    .font(.system(size: 13)).foregroundStyle(Theme.textDim)
                    .padding(14).frame(maxWidth: .infinity, alignment: .leading)
                    .card(radius: 12)
            } else {
                ScrollView(.horizontal) {
                    LazyHStack(alignment: .top, spacing: 20) {
                        ForEach(Array(items.enumerated()), id: \.element.id) { i, item in card(item, i + 1) }
                    }
                    .padding(.horizontal, 8).padding(.vertical, 12)
                }
                .scrollIndicators(.never)
            }
        }
        .padding(.horizontal, 8).padding(.top, 6)
    }
}

/// Trending rows on top of Movies or Series, then the "All" heading.
struct TrendingRows<Item: Identifiable, Card: View>: View {
    let kindLabel: String
    let rows: [TrendingMatch<Item>]
    @ViewBuilder var card: (Item, Int) -> Card
    @EnvironmentObject var settings: AppSettings

    var body: some View {
        let filled = rows.filter { !$0.items.isEmpty }
        if filled.isEmpty {
            TrendingRow(title: Trending.listTitle("top", region: settings.trendingRegion), items: [Item](), card: card)
        } else {
            ForEach(filled) { row in TrendingRow(title: row.title, items: row.items, card: card) }
        }
        Text("All \(kindLabel)").font(.system(size: 15, weight: .semibold)).foregroundStyle(Theme.textDim)
            .padding(.top, 6).padding(.horizontal, 16).frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct TrendingMatch<Item>: Identifiable {
    let title: String
    let items: [Item]
    var id: String { title }
}

/// Matches every enabled chart for `kind` against the playlist, off the main thread.
@MainActor
func trendingMatches<T: Sendable>(_ kind: String, _ all: [T], blocked: Set<String>,
                                  id: @escaping @Sendable (T) -> String, tmdb: @escaping @Sendable (T) -> String,
                                  name: @escaping @Sendable (T) -> String, year: @escaping @Sendable (T) -> Int,
                                  cat: @escaping @Sendable (T) -> String) async -> [TrendingMatch<T>] {
    let s = AppSettings.shared
    guard s.showTrending else { return [] }
    let region = s.trendingRegion
    let charts = Trending.enabledLists().map { (Trending.listTitle($0, region: region), Trending.shared.charts[kind + ":" + $0] ?? []) }
    return await Task.detached(priority: .utility) {
        charts.map { title, chart in
            TrendingMatch(title: title, items: TitleMatch.match(chart, all, limit: 40, id: id, tmdb: tmdb, name: name, year: year) { !blocked.contains(cat($0)) })
        }
    }.value
}

/// Recomputes the Trending matches when the list, the chart or the hidden groups change.
struct TrendingKey: Hashable {
    let items: Int
    let charts: [String: [TMDBTitle]]
    let blocked: Set<String>
    let on: Bool
    let services: Set<String>
}

/// Title + search on top, group sidebar on the left, content on the right.
/// Scroll anchor at the top of the Movies and Series grids.
let browseTopId = "browse-top"

struct BrowseLayout<Content: View>: View {
    let title: String
    let kind: String            // "vod" or "series"
    let categories: [Category]
    let counts: [String: Int]
    let total: Int
    @Binding var selected: String
    @Binding var search: String
    @Binding var sort: String
    @ViewBuilder var content: () -> Content
    @EnvironmentObject var settings: AppSettings

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack(spacing: 18) {
                Text(title).font(.system(size: 30, weight: .heavy)).tracking(-0.5)
                SearchField(placeholder: "Search \(title.lowercased())", text: $search).frame(maxWidth: 460)
                Spacer()
                Menu {
                    Picker("Sort by", selection: $sort) {
                        ForEach(VODSort.allCases) { Text($0.title).tag($0.rawValue) }
                    }
                    .pickerStyle(.inline)
                } label: {
                    Label(VODSort(rawValue: sort)?.title ?? "Sort", systemImage: "arrow.up.arrow.down")
                        .font(.system(size: 12, weight: .semibold))
                }
                .menuStyle(.borderlessButton)
                .fixedSize()
                .padding(.horizontal, 12).frame(height: 36)
                .card(radius: 12)
            }
            .frame(height: 50)
            HStack(alignment: .top, spacing: 16) {
                CategorySidebar(items: items, selected: $selected,
                                onMove: { settings.moveCategory(kind, in: categories, from: $0, to: $1) },
                                onShift: { settings.shiftCategory(kind, in: categories, id: $0, step: $1) })
                    .frame(width: 210)
                ScrollViewReader { proxy in
                    content().frame(maxWidth: .infinity, maxHeight: .infinity)
                        .onChange(of: selected) { _, _ in
                            // A new group starts from its first title.
                            proxy.scrollTo(browseTopId, anchor: .top)
                        }
                }
            }
        }
        .padding(.horizontal, 20).padding(.top, 32).padding(.bottom, 16)
    }

    private var items: [CategorySidebar.Item] {
        [.init(id: "", name: "All", count: total, icon: "square.grid.2x2")]
        + settings.ordered(categories, kind: kind).filter { !settings.isHidden(kind + ":" + $0.id) }.map {
            .init(id: $0.id, name: $0.name, count: counts[$0.id],
                  locked: settings.isLocked(kind + ":" + $0.id, name: $0.name))
        }
    }
}

extension AppSettings {
    /// Category ids hidden or PIN-locked right now, for "All" lists.
    func blocked(_ kind: String, _ cats: [Category]) -> Set<String> {
        Set(cats.filter { isHidden(kind + ":" + $0.id) || isLocked(kind + ":" + $0.id, name: $0.name) }.map(\.id))
    }
}

/// Full-window player for movies and episodes, with resume.
struct VODPlayer: View {
    let url: URL
    let title: String
    let resumeKey: String
    var onClose: () -> Void
    @EnvironmentObject var library: Library
    @StateObject private var player = MPVPlayer()
    @State private var startedFullScreen = false

    var body: some View {
        ZStack {
            Color.black
            VideoSurface(player: player)
            PlayerOverlay(player: player, isLive: false)
        }
        .ignoresSafeArea()
        .overlay(alignment: .topLeading) {
            HStack(spacing: 12) {
                Button { close() } label: {
                    Label("Back", systemImage: "chevron.left").padding(.horizontal, 10).padding(.vertical, 6)
                        .background(.black.opacity(0.5), in: Capsule())
                }
                .buttonStyle(.plain)
                .keyboardShortcut(.cancelAction)
                Text(title).font(.headline).shadow(radius: 4)
            }
            .foregroundStyle(.white)
            .padding(16)
        }
        .background {
            Group {
                Button("") { player.togglePause() }.keyboardShortcut(.space, modifiers: [])
                Button("") { player.seek(by: -Double(AppSettings.shared.seekBack)) }.keyboardShortcut(.leftArrow, modifiers: [])
                Button("") { player.seek(by: Double(AppSettings.shared.seekForward)) }.keyboardShortcut(.rightArrow, modifiers: [])
                Button("") { AppWindow.toggleFullScreen() }.keyboardShortcut("f", modifiers: [])
            }
            .opacity(0)
        }
        .onAppear {
            startedFullScreen = AppWindow.isFullScreen
            player.load(url, start: library.resumePosition(resumeKey))
        }
        .onDisappear { saveProgress(); player.stop() }
        // Save the spot every 30 s and when the app quits, not only when the player is closed,
        // so quitting (or a crash) mid-movie still resumes in the right place.
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(30))
                if !Task.isCancelled { saveProgress() }
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: NSApplication.willTerminateNotification)) { _ in saveProgress() }
    }

    private func close() {
        saveProgress()
        player.stop()
        // Leave full screen again if the player is what put the window there.
        if AppWindow.isFullScreen && !startedFullScreen { AppWindow.toggleFullScreen() }
        onClose()
    }

    private func saveProgress() {
        // Closed before the stream started: keep the progress saved earlier instead of wiping it.
        guard player.duration > 0 else { return }
        library.saveResume(resumeKey, seconds: player.position, duration: player.duration)
    }
}

/// Movies and episodes play inside the main window (not a sheet), so the window can go full screen.
@MainActor
final class Playback: ObservableObject {
    @Published var request: PlayRequest?
}

struct PlayRequest: Identifiable {
    let url: URL
    let item: HistoryItem
    var title: String { item.title }
    var key: String { item.key }
    var id: String { key }
}

// MARK: Movies

struct MoviesView: View {
    let api: XtreamAPI
    @EnvironmentObject var library: Library
    @EnvironmentObject var settings: AppSettings
    @State private var categories: [Category] = []
    @State private var movies: [Movie] = []
    @State private var category = ""
    @State private var search = ""
    @EnvironmentObject var playback: Playback
    @State private var error: String?
    @ObservedObject private var trending = Trending.shared
    @State private var trendingRows: [TrendingMatch<Movie>] = []
    @State private var hovered: Movie?
    @State private var inGrid = false

    private var cacheKey: String { "vod-" + api.credentials.username + "-" + api.credentials.server }

    private func card(_ m: Movie, rank: Int = 0) -> some View {
        Button {
            if ExternalPlayer.openIfPreferred(api.movieURL(m)) { return }
            playback.request = PlayRequest(url: api.movieURL(m), item: HistoryItem(
                kind: .movie, streamId: m.id, ext: m.container, title: m.name, subtitle: "Movie", image: m.poster))
        } label: {
            PosterCard(title: m.name, image: m.poster,
                       subtitle: library.resumePosition("movie." + m.id) > 0 ? "Resume" : meta(year: m.year, rating: m.rating),
                       rank: rank, onHover: { if $0 { hovered = m } })
        }
        .buttonStyle(.plain)
    }

    var body: some View {
        let blocked = settings.blocked("vod", categories)
        let filtered = movies.filter {
            (category.isEmpty ? !blocked.contains($0.categoryId) : $0.categoryId == category) &&
            (search.isEmpty || $0.name.localizedCaseInsensitiveContains(search))
        }
        let shown = (VODSort(rawValue: settings.vodSort) ?? .provider).apply(filtered,
            name: \.name, added: \.added, year: \.year, rating: { Double($0.rating) ?? 0 })
        BrowseLayout(title: "Movies", kind: "vod", categories: categories,
                     counts: Dictionary(grouping: movies, by: \.categoryId).mapValues(\.count),
                     total: movies.count, selected: $category, search: $search, sort: $settings.vodSort) {
          VStack(spacing: 12) {
            if settings.trailerPreviews && Trending.hasKey && !shown.isEmpty {
                let m = hovered ?? trendingRows.first(where: { !$0.items.isEmpty })?.items.first ?? shown.first
                PreviewHero(title: m.map { PreviewTitle(kind: "vod", id: $0.id, tmdb: $0.tmdb, name: $0.name, year: $0.year,
                                                        meta: meta(year: $0.year, rating: $0.rating), poster: $0.poster) },
                            active: inGrid && hovered != nil)
            }
            ScrollView {
                Color.clear.frame(height: 0).id(browseTopId)
                if category.isEmpty && search.isEmpty && settings.showTrending {
                    TrendingRows(kindLabel: "movies", rows: trendingRows) { m, rank in card(m, rank: rank) }
                }
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 150, maximum: 170), spacing: 20)], spacing: 24) {
                    ForEach(shown) { m in card(m) }
                }
                .padding(.horizontal, 8).padding(.vertical, 10)
            }
            .onHover { inGrid = $0 }
          }
        }
        .overlay { if movies.isEmpty && error == nil { ProgressView() } }
        .overlay { if let error { Text(error).foregroundStyle(Theme.textDim) } }
        .task(id: settings.lastPlaylistUpdate) { await load() }   // reloads after each playlist update
        .task(id: settings.tmdbKey + settings.trendingRegion + String(settings.showTrending) + settings.trendingServices.sorted().joined()) { await trending.ensure("vod") }
        .task(id: TrendingKey(items: movies.count, charts: trending.charts, blocked: blocked, on: settings.showTrending, services: settings.trendingServices)) {
            trendingRows = await trendingMatches("vod", movies, blocked: blocked,
                id: { $0.id }, tmdb: { $0.tmdb }, name: { $0.name }, year: { $0.year }, cat: { $0.categoryId })
        }
    }

    private func load() async {
        if let c = await DiskCache.shared.read(cacheKey, as: CachedVOD.self) { categories = c.categories; movies = c.movies }
        do {
            async let c = api.vodCategories()
            async let m = api.vodStreams()
            let (cats, mov) = try await (c, m)
            categories = cats; movies = mov
            await DiskCache.shared.write(cacheKey, CachedVOD(categories: cats, movies: mov))
        } catch { if movies.isEmpty { self.error = error.localizedDescription } }
    }
}

struct CachedVOD: Codable { let categories: [Category]; let movies: [Movie] }
struct CachedSeries: Codable { let categories: [Category]; let series: [Series] }

// MARK: Series

struct SeriesView: View {
    let api: XtreamAPI
    @EnvironmentObject var library: Library
    @EnvironmentObject var settings: AppSettings
    @State private var categories: [Category] = []
    @State private var items: [Series] = []
    @State private var category = ""
    @State private var search = ""
    @State private var open: Series?
    @State private var error: String?
    @ObservedObject private var trending = Trending.shared
    @State private var trendingRows: [TrendingMatch<Series>] = []
    @State private var hovered: Series?
    @State private var inGrid = false

    private var cacheKey: String { "series-" + api.credentials.username + "-" + api.credentials.server }

    var body: some View {
        let blocked = settings.blocked("series", categories)
        let filtered = items.filter {
            (category.isEmpty ? !blocked.contains($0.categoryId) : $0.categoryId == category) &&
            (search.isEmpty || $0.name.localizedCaseInsensitiveContains(search))
        }
        let shown = (VODSort(rawValue: settings.seriesSort) ?? .provider).apply(filtered,
            name: \.name, added: \.added, year: \.year, rating: { Double($0.rating) ?? 0 })
        Group {
            if let s = open {
                SeriesDetail(api: api, series: s) { open = nil }
            } else {
                BrowseLayout(title: "Series", kind: "series", categories: categories,
                             counts: Dictionary(grouping: items, by: \.categoryId).mapValues(\.count),
                             total: items.count, selected: $category, search: $search, sort: $settings.seriesSort) {
                  VStack(spacing: 12) {
                    if settings.trailerPreviews && Trending.hasKey && !shown.isEmpty {
                        let s = hovered ?? trendingRows.first(where: { !$0.items.isEmpty })?.items.first ?? shown.first
                        PreviewHero(title: s.map { PreviewTitle(kind: "series", id: $0.id, tmdb: $0.tmdb, name: $0.name, year: $0.year,
                                                                meta: meta(year: $0.year, rating: $0.rating), poster: $0.cover, plot: $0.plot) },
                                    active: inGrid && hovered != nil)
                    }
                    ScrollView {
                        Color.clear.frame(height: 0).id(browseTopId)
                        if category.isEmpty && search.isEmpty && settings.showTrending {
                            TrendingRows(kindLabel: "series", rows: trendingRows) { s, rank in
                                Button { open = s } label: {
                                    PosterCard(title: s.name, image: s.cover, subtitle: meta(year: s.year, rating: s.rating), rank: rank,
                                               onHover: { if $0 { hovered = s } })
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 150, maximum: 170), spacing: 20)], spacing: 24) {
                            ForEach(shown) { s in
                                Button { open = s } label: {
                                    PosterCard(title: s.name, image: s.cover, subtitle: meta(year: s.year, rating: s.rating),
                                               onHover: { if $0 { hovered = s } })
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 8).padding(.vertical, 10)
                    }
                    .onHover { inGrid = $0 }
                  }
                }
                .overlay { if items.isEmpty && error == nil { ProgressView() } }
                .overlay { if let error { Text(error).foregroundStyle(Theme.textDim) } }
            }
        }
        .task(id: settings.lastPlaylistUpdate) { await load() }   // reloads after each playlist update
        .task(id: settings.tmdbKey + settings.trendingRegion + String(settings.showTrending) + settings.trendingServices.sorted().joined()) { await trending.ensure("series") }
        .task(id: TrendingKey(items: items.count, charts: trending.charts, blocked: blocked, on: settings.showTrending, services: settings.trendingServices)) {
            trendingRows = await trendingMatches("series", items, blocked: blocked,
                id: { $0.id }, tmdb: { $0.tmdb }, name: { $0.name }, year: { $0.year }, cat: { $0.categoryId })
        }
    }

    private func load() async {
        guard items.isEmpty else { return }
        if let c = await DiskCache.shared.read(cacheKey, as: CachedSeries.self) { categories = c.categories; items = c.series }
        do {
            async let c = api.seriesCategories()
            async let s = api.series()
            let (cats, ser) = try await (c, s)
            categories = cats; items = ser
            await DiskCache.shared.write(cacheKey, CachedSeries(categories: cats, series: ser))
        } catch { if items.isEmpty { self.error = error.localizedDescription } }
    }
}

struct SeriesDetail: View {
    let api: XtreamAPI
    let series: Series
    var onBack: () -> Void
    @EnvironmentObject var library: Library
    @State private var info: SeriesInfo?
    @State private var season = 1
    @EnvironmentObject var playback: Playback

    var body: some View {
        let seasons = (info?.seasons.keys.sorted()) ?? []
        let episodes = info?.seasons[season] ?? []
        ZStack(alignment: .top) {
            Backdrop(backdrop: info?.backdrops.first ?? "", poster: series.cover)
                .frame(height: 540)
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Button(action: onBack) { Label("Series", systemImage: "chevron.left") }
                        .buttonStyle(.plain).foregroundStyle(Theme.accent)
                        .keyboardShortcut(.cancelAction)
                    Text(series.name).font(.system(size: 48, weight: .heavy)).tracking(-0.8).lineLimit(2)
                        .frame(maxWidth: 640, alignment: .leading)
                    Text(metaLine(seasons.count)).font(.system(size: 14, weight: .medium)).foregroundStyle(Theme.text.opacity(0.75))
                    if !series.plot.isEmpty {
                        Text(series.plot).font(.system(size: 14)).foregroundStyle(Theme.text.opacity(0.7)).lineLimit(4)
                            .frame(maxWidth: 560, alignment: .leading)
                    }
                    HStack(spacing: 10) {
                        if let next = nextEpisode() {
                            Button { play(next.0) } label: {
                                Label("\(next.1 ? "Resume" : "Play") S\(next.0.season) E\(next.0.episodeNum)", systemImage: "play.fill")
                                    .font(.system(size: 14, weight: .bold))
                                    .padding(.horizontal, 22).frame(height: 42)
                                    .background(Theme.gradient, in: Capsule())
                                    .shadow(color: Theme.violet.opacity(0.45), radius: 12, y: 6)
                            }
                            .buttonStyle(.plain)
                        }
                        if seasons.count > 1 {
                            Picker("", selection: $season) {
                                ForEach(seasons, id: \.self) { n in
                                    Text("Season \(n)  ·  \(info?.seasons[n]?.count ?? 0) episodes").tag(n)
                                }
                            }
                            .pickerStyle(.menu)
                            .labelsHidden()
                            .fixedSize()
                        } else if let only = seasons.first {
                            Text("Season \(only)").font(.headline).foregroundStyle(Theme.textDim)
                        }
                    }
                    .padding(.top, 8)
                    if info == nil { ProgressView().padding(.top, 20) }
                    LazyVStack(spacing: 8) {
                        ForEach(episodes) { ep in
                            Button { play(ep) } label: { episodeRow(ep) }
                                .buttonStyle(.plain)
                        }
                    }
                    .padding(.top, 18)
                }
                .padding(.horizontal, 36).padding(.top, 20).padding(.bottom, 28)
            }
        }
        .task {
            info = try? await api.seriesInfo(series.id)
            if let next = nextEpisode() { season = next.0.season }
            else if let first = info?.seasons.keys.sorted().first { season = first }
        }
    }

    private func metaLine(_ seasonCount: Int) -> String {
        var parts: [String] = []
        if series.year > 0 { parts.append(String(series.year)) }
        if let g = info?.genre, !g.isEmpty { parts.append(g) }
        if seasonCount > 0 { parts.append(seasonCount == 1 ? "1 season" : "\(seasonCount) seasons") }
        if let r = Double(series.rating), r > 0 { parts.append("★ " + String(format: "%.1f", r)) }
        return parts.joined(separator: "  ·  ")
    }

    private func historyItem(_ ep: Episode) -> HistoryItem? { library.history.first { $0.key == "ep." + ep.id } }

    /// The episode to resume (last one started and not finished), else the one after the last watched, else the first.
    private func nextEpisode() -> (Episode, Bool)? {
        guard let info else { return nil }
        let all = info.seasons.keys.sorted().flatMap { info.seasons[$0] ?? [] }
        guard !all.isEmpty else { return nil }
        let watched = library.history.filter { $0.kind == .episode && $0.seriesId == series.id }
        guard let last = watched.first, let i = all.firstIndex(where: { "ep." + $0.id == last.key }) else { return (all[0], false) }
        if last.inProgress { return (all[i], true) }
        return (all[min(i + 1, all.count - 1)], false)
    }

    private func episodeRow(_ ep: Episode) -> some View {
        let h = historyItem(ep)
        let done = (h?.progress ?? 0) >= 0.95
        let started = h?.inProgress ?? false
        var meta: [String] = []
        if !ep.airDate.isEmpty { meta.append(ep.airDate) }
        if !ep.length.isEmpty { meta.append(ep.length) }
        if let h, started { meta.append(HomeView.left(h)) }
        return HStack(spacing: 16) {
            ZStack(alignment: .bottomLeading) {
                RemoteImage(url: ep.image.isEmpty ? series.cover : ep.image, maxPixel: 400, contentMode: .fill)
                    .frame(width: 160, height: 90).clipped()
                Text(String(format: "S%02dE%02d", ep.season, ep.episodeNum))
                    .font(.system(size: 9, weight: .heavy))
                    .padding(.horizontal, 5).padding(.vertical, 2)
                    .background(.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 4))
                    .padding(6).padding(.bottom, started ? 4 : 0)
                if started { GradientBar(value: h?.progress ?? 0, height: 4) }
            }
            // The progress bar takes all the width it's offered; pin the thumbnail's size so a
            // part-watched episode doesn't push its title to the far right.
            .frame(width: 160, height: 90)
            .overlay(alignment: .topTrailing) {
                if done {
                    Image(systemName: "checkmark.circle.fill").font(.system(size: 16)).foregroundStyle(.white, .green).padding(6)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 10))
            VStack(alignment: .leading, spacing: 4) {
                Text("\(ep.episodeNum). \(ep.shortTitle)").font(.system(size: 15, weight: .bold)).lineLimit(1)
                if !meta.isEmpty { Text(meta.joined(separator: " · ")).font(.system(size: 11.5)).foregroundStyle(Theme.textDim) }
                if !ep.plot.isEmpty { Text(ep.plot).font(.system(size: 12)).foregroundStyle(Theme.text.opacity(0.65)).lineLimit(2) }
            }
            Spacer(minLength: 0)
            Image(systemName: "play.fill").foregroundStyle(Theme.accent).padding(.trailing, 8)
        }
        .padding(8)
        .background(Theme.background.opacity(0.55), in: RoundedRectangle(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(started ? AnyShapeStyle(Theme.gradient) : AnyShapeStyle(Theme.stroke), lineWidth: started ? 1.5 : 1))
        .contentShape(Rectangle())
    }

    private func play(_ ep: Episode) {
        if ExternalPlayer.openIfPreferred(api.episodeURL(ep)) { return }
        playback.request = PlayRequest(url: api.episodeURL(ep), item: HistoryItem(
            kind: .episode, streamId: ep.id, ext: ep.container, title: series.name,
            subtitle: "S\(ep.season) E\(ep.episodeNum) · \(ep.shortTitle)", image: series.cover, seriesId: series.id))
    }
}
