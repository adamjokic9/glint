import AppKit
import SwiftUI

// MARK: Shared pieces

struct PosterCard: View {
    let title: String
    let image: String
    let subtitle: String

    @State private var hover = false

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            RemoteImage(url: image, maxPixel: 360, contentMode: .fill)
                .frame(width: 150, height: 225)
                .clipShape(RoundedRectangle(cornerRadius: 14))
                .overlay(RoundedRectangle(cornerRadius: 14).stroke(hover ? AnyShapeStyle(Theme.gradient) : AnyShapeStyle(Theme.stroke), lineWidth: hover ? 2.5 : 1))
                .scaleEffect(hover ? 1.04 : 1)
                .shadow(color: hover ? Theme.violet.opacity(0.45) : .black.opacity(0.3), radius: hover ? 18 : 8, y: 8)
            Text(title).lineLimit(2).font(.system(size: 12, weight: .medium)).frame(width: 150, alignment: .leading)
            if !subtitle.isEmpty { Text(subtitle).font(.caption2).foregroundStyle(Theme.textDim) }
        }
        .onHover { h in withAnimation(.easeOut(duration: 0.12)) { hover = h } }
    }
}

/// "2005 · ★ 7.8"
func meta(year: Int, rating: String) -> String {
    var parts: [String] = []
    if year > 0 { parts.append(String(year)) }
    if let r = Double(rating), r > 0 { parts.append("★ " + (r == r.rounded() ? String(Int(r)) : String(format: "%.1f", r))) }
    return parts.joined(separator: " · ")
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
    @State private var groupsFolded = false
    private var folded: Bool { settings.collapseSidebars && groupsFolded }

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
                                onShift: { settings.shiftCategory(kind, in: categories, id: $0, step: $1) },
                                collapsed: folded,
                                onExpand: { withAnimation(.snappy(duration: 0.25)) { groupsFolded = false } })
                    .frame(width: folded ? CategorySidebar.collapsedWidth : 210)
                ScrollViewReader { proxy in
                    content().frame(maxWidth: .infinity, maxHeight: .infinity)
                        .onChange(of: selected) { _, _ in
                            // A new group starts from its first title.
                            proxy.scrollTo(browseTopId, anchor: .top)
                            if settings.collapseSidebars { withAnimation(.snappy(duration: 0.25)) { groupsFolded = true } }
                        }
                }
                .onHover { inside in
                    if inside && !groupsFolded { withAnimation(.snappy(duration: 0.25)) { groupsFolded = true } }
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
                Button("") { NSApp.keyWindow?.toggleFullScreen(nil) }.keyboardShortcut("f", modifiers: [])
            }
            .opacity(0)
        }
        .onAppear {
            startedFullScreen = NSApp.keyWindow?.styleMask.contains(.fullScreen) ?? false
            player.load(url, start: library.resumePosition(resumeKey))
        }
        .onDisappear { saveProgress(); player.stop() }
    }

    private func close() {
        saveProgress()
        player.stop()
        // Leave full screen again if the player is what put the window there.
        if let w = NSApp.keyWindow, w.styleMask.contains(.fullScreen), !startedFullScreen { w.toggleFullScreen(nil) }
        onClose()
    }

    private func saveProgress() {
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

    private var cacheKey: String { "vod-" + api.credentials.username + "-" + api.credentials.server }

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
            ScrollView {
                Color.clear.frame(height: 0).id(browseTopId)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 150, maximum: 170), spacing: 20)], spacing: 24) {
                    ForEach(shown) { m in
                        Button {
                            if ExternalPlayer.openIfPreferred(api.movieURL(m)) { return }
                            playback.request = PlayRequest(url: api.movieURL(m), item: HistoryItem(
                                kind: .movie, streamId: m.id, ext: m.container, title: m.name, subtitle: "Movie", image: m.poster))
                        } label: {
                            PosterCard(title: m.name, image: m.poster,
                                       subtitle: library.resumePosition("movie." + m.id) > 0 ? "Resume" : meta(year: m.year, rating: m.rating))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 8).padding(.vertical, 10)
            }
        }
        .overlay { if movies.isEmpty && error == nil { ProgressView() } }
        .overlay { if let error { Text(error).foregroundStyle(Theme.textDim) } }
        .task(id: settings.lastPlaylistUpdate) { await load() }   // reloads after each playlist update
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
                    ScrollView {
                        Color.clear.frame(height: 0).id(browseTopId)
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 150, maximum: 170), spacing: 20)], spacing: 24) {
                            ForEach(shown) { s in
                                Button { open = s } label: {
                                    PosterCard(title: s.name, image: s.cover, subtitle: meta(year: s.year, rating: s.rating))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 8).padding(.vertical, 10)
                    }
                }
                .overlay { if items.isEmpty && error == nil { ProgressView() } }
                .overlay { if let error { Text(error).foregroundStyle(Theme.textDim) } }
            }
        }
        .task(id: settings.lastPlaylistUpdate) { await load() }   // reloads after each playlist update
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
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                Button(action: onBack) { Label("Series", systemImage: "chevron.left") }
                    .buttonStyle(.plain).foregroundStyle(Theme.accent)
                    .keyboardShortcut(.cancelAction)
                HStack(alignment: .top, spacing: 24) {
                    RemoteImage(url: series.cover, maxPixel: 400, contentMode: .fill)
                        .frame(width: 180, height: 270).clipShape(RoundedRectangle(cornerRadius: 12))
                    VStack(alignment: .leading, spacing: 10) {
                        Text(series.name).font(.largeTitle.weight(.semibold))
                        if !series.plot.isEmpty { Text(series.plot).foregroundStyle(Theme.textDim).lineLimit(6) }
                        if seasons.count > 1 {
                            Picker("", selection: $season) {
                                ForEach(seasons, id: \.self) { n in
                                    Text("Season \(n)  ·  \(info?.seasons[n]?.count ?? 0) episodes").tag(n)
                                }
                            }
                            .pickerStyle(.menu)
                            .labelsHidden()
                            .fixedSize()
                            .padding(.top, 6)
                        } else if let only = seasons.first {
                            Text("Season \(only)").font(.headline).foregroundStyle(Theme.textDim).padding(.top, 6)
                        }
                    }
                }
                if info == nil { ProgressView() }
                ForEach(info?.seasons[season] ?? []) { ep in
                    let key = "ep." + ep.id
                    Button {
                        if ExternalPlayer.openIfPreferred(api.episodeURL(ep)) { return }
                        playback.request = PlayRequest(url: api.episodeURL(ep), item: HistoryItem(
                            kind: .episode, streamId: ep.id, ext: ep.container, title: series.name,
                            subtitle: "S\(ep.season) E\(ep.episodeNum) · \(ep.shortTitle)", image: series.cover))
                    } label: {
                        HStack(spacing: 14) {
                            Text("\(ep.episodeNum)").font(.title3.monospacedDigit()).foregroundStyle(Theme.textDim).frame(width: 34)
                            VStack(alignment: .leading, spacing: 3) {
                                Text(ep.shortTitle).font(.headline).lineLimit(1)
                                if !ep.plot.isEmpty { Text(ep.plot).font(.caption).foregroundStyle(Theme.textDim).lineLimit(2) }
                            }
                            Spacer()
                            if library.resumePosition(key) > 0 { Text("Resume").font(.caption).foregroundStyle(Theme.accent) }
                            Image(systemName: "play.fill").foregroundStyle(Theme.accent)
                        }
                        .padding(14)
                        .card(radius: 14)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(24).padding(.top, 10)
        }
        .task {
            info = try? await api.seriesInfo(series.id)
            if let first = info?.seasons.keys.sorted().first { season = first }
        }
    }
}
