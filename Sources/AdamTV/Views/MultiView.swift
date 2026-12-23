import SwiftUI

/// Up to four live channels at once, each with its own lightweight player. One tile has the sound.
@MainActor
final class MultiViewModel: ObservableObject {
    struct Tile: Identifiable {
        let id = UUID()
        var channel: Channel
        let player: MPVPlayer
    }

    enum PickPurpose: Identifiable, Equatable {
        case add
        case change(UUID)
        var id: String {
            switch self { case .add: return "add"; case .change(let u): return u.uuidString }
        }
        var title: String { if case .add = self { return "Add a screen" } else { return "Change channel" } }
        var adds: Bool { if case .add = self { return true } else { return false } }
    }

    static let maxTiles = 4

    @Published private(set) var tiles: [Tile] = []
    @Published var audio: UUID?
    @Published private(set) var active = false

    var audioChannel: Channel? { tiles.first { $0.id == audio }?.channel ?? tiles.first?.channel }

    func start(with ch: Channel?, api: XtreamAPI) {
        stopAll()
        active = true
        if let ch { add(ch, api: api) }
    }

    /// Opens several channels at once (Multiview from Sports).
    func start(with list: [Channel], api: XtreamAPI) {
        stopAll()
        active = true
        for ch in list.prefix(Self.maxTiles) { add(ch, api: api) }
    }

    func connectionWarning(adding: Bool, max: Int) -> String? {
        let count = tiles.count + (adding ? 1 : 0)
        guard count > max else { return nil }
        return "Your account allows \(max) stream\(max == 1 ? "" : "s") at once, so another screen may not play."
    }

    func pick(_ ch: Channel, for purpose: PickPurpose, api: XtreamAPI) {
        switch purpose {
        case .add: add(ch, api: api)
        case .change(let id):
            guard let i = tiles.firstIndex(where: { $0.id == id }) else { return }
            tiles[i].channel = ch
            tiles[i].player.load(api.liveURL(ch), live: true)
            applyAudio()
        }
    }

    private func add(_ ch: Channel, api: XtreamAPI) {
        guard tiles.count < Self.maxTiles else { return }
        let p = MPVPlayer()
        p.prop("demuxer-max-bytes", "24MiB")
        p.prop("demuxer-max-back-bytes", "4MiB")
        let tile = Tile(channel: ch, player: p)
        tiles.append(tile)
        if audio == nil { audio = tile.id }
        p.load(api.liveURL(ch), live: true)
        applyAudio()
    }

    func remove(_ id: UUID) {
        guard let i = tiles.firstIndex(where: { $0.id == id }) else { return }
        let t = tiles.remove(at: i)
        release(t.player)
        if audio == id { audio = tiles.first?.id }
        applyAudio()
    }

    func listen(_ id: UUID) { audio = id; applyAudio() }

    private func applyAudio() {
        for t in tiles { t.player.prop("mute", t.id == audio ? "no" : "yes") }
    }

    func stopAll() {
        for t in tiles { release(t.player) }
        tiles = []
        audio = nil
        active = false
    }

    /// Stop at once; let the player go a moment later so the stream closes cleanly.
    private func release(_ p: MPVPlayer) {
        p.stop()
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) { _ = p }
    }
}

struct MultiView: View {
    @ObservedObject var model: MultiViewModel
    @ObservedObject var store: LiveStore
    var onPick: (MultiViewModel.PickPurpose) -> Void
    var onExit: () -> Void
    @FocusState private var focused: Bool

    var body: some View {
        let tiles = model.tiles
        GeometryReader { geo in
            let w = geo.size.width, h = geo.size.height
            Group {
                switch tiles.count {
                case 0:
                    addCell.frame(width: w, height: h)
                case 1:
                    tile(tiles[0]).frame(width: w, height: h)
                case 2:
                    HStack(spacing: 0) {
                        tile(tiles[0]).frame(width: w / 2, height: h)
                        tile(tiles[1]).frame(width: w / 2, height: h)
                    }
                default:
                    VStack(spacing: 0) {
                        HStack(spacing: 0) {
                            tile(tiles[0]).frame(width: w / 2, height: h / 2)
                            tile(tiles[1]).frame(width: w / 2, height: h / 2)
                        }
                        HStack(spacing: 0) {
                            tile(tiles[2]).frame(width: w / 2, height: h / 2)
                            if tiles.count > 3 { tile(tiles[3]).frame(width: w / 2, height: h / 2) }
                            else { addCell.frame(width: w / 2, height: h / 2) }
                        }
                    }
                }
            }
        }
        .background(Color.black)
        .ignoresSafeArea()
        .overlay(alignment: .topLeading) {
            Button { onExit() } label: {
                Label("Back to guide", systemImage: "chevron.left").font(.system(size: 12, weight: .semibold))
                    .padding(.horizontal, 10).padding(.vertical, 6)
                    .background(.black.opacity(0.55), in: Capsule())
            }
            .buttonStyle(.plain).padding(14)
        }
        .overlay(alignment: .topTrailing) {
            if tiles.count < MultiViewModel.maxTiles && tiles.count != 3 && !tiles.isEmpty {
                Button { onPick(.add) } label: {
                    Label("Add screen", systemImage: "plus").font(.system(size: 12, weight: .semibold))
                        .padding(.horizontal, 10).padding(.vertical, 6)
                        .background(.black.opacity(0.55), in: Capsule())
                }
                .buttonStyle(.plain).padding(14)
            }
        }
        .focusable()
        .focusEffectDisabled()
        .focused($focused)
        .onAppear { focused = true }
        .onKeyPress(.escape) { onExit(); return .handled }
    }

    private var addCell: some View {
        Button { onPick(.add) } label: {
            VStack(spacing: 8) {
                Image(systemName: "plus.circle").font(.system(size: 34, weight: .light))
                Text("Add a screen").font(.callout.weight(.semibold))
            }
            .foregroundStyle(Theme.textDim)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Color.white.opacity(0.03))
            .overlay(Rectangle().stroke(Color.white.opacity(0.12), lineWidth: 0.5))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func tile(_ t: MultiViewModel.Tile) -> some View {
        let hasAudio = t.id == model.audio
        return ZStack(alignment: .bottomLeading) {
            Color.black
            VideoSurface(player: t.player)
            TileStatus(player: t.player)
            HStack(spacing: 6) {
                if hasAudio { Image(systemName: "speaker.wave.2.fill").font(.caption) }
                Text(t.channel.name).font(.system(size: 12, weight: .semibold)).lineLimit(1)
            }
            .padding(.horizontal, 8).padding(.vertical, 4)
            .background(.black.opacity(0.55), in: Capsule())
            .padding(10)
        }
        .overlay(Rectangle().stroke(hasAudio ? Theme.accent : Color.white.opacity(0.15), lineWidth: hasAudio ? 2 : 0.5))
        .contentShape(Rectangle())
        .onTapGesture(count: 2) { fullScreen(t) }
        .onTapGesture { model.listen(t.id) }
        .onLongPressGesture(minimumDuration: 0.5) { model.listen(t.id) }
        .contextMenu {
            Button("Listen to this screen") { model.listen(t.id) }
            Button("Change channel…") { onPick(.change(t.id)) }
            if model.tiles.count < MultiViewModel.maxTiles { Button("Add screen…") { onPick(.add) } }
            Button("Full screen") { fullScreen(t) }
            Divider()
            Button("Remove", role: .destructive) { model.remove(t.id) }
        }
    }

    /// Back to a single full-screen channel.
    private func fullScreen(_ t: MultiViewModel.Tile) {
        let ch = t.channel
        model.stopAll()
        store.current = nil
        store.play(ch)
        // store.fullScreen stays on, so this lands in single full screen.
    }
}

private struct TileStatus: View {
    @ObservedObject var player: MPVPlayer

    var body: some View {
        ZStack {
            if player.buffering && player.error == nil { ProgressView().tint(.white) }
            if let e = player.error {
                Text(e).font(.caption).multilineTextAlignment(.center).foregroundStyle(.white.opacity(0.8)).padding()
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .allowsHitTesting(false)
    }
}

/// Choose a channel for a multiview screen: groups, search and the channel list.
struct ChannelPicker: View {
    @ObservedObject var store: LiveStore
    let title: String
    let warning: String?
    var onPick: (Channel) -> Void
    var onCancel: () -> Void
    @EnvironmentObject var library: Library
    @State private var group = LiveStore.allId
    @State private var query = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(title).font(.title2.weight(.heavy))
                Spacer()
                SearchField(placeholder: "Search channels", text: $query).frame(width: 260)
                Button("Cancel", action: onCancel).keyboardShortcut(.cancelAction)
            }
            if let warning {
                Label(warning, systemImage: "exclamationmark.triangle.fill").font(.callout).foregroundStyle(.orange)
            }
            HStack(alignment: .top, spacing: 12) {
                CategorySidebar(items: groups, selected: $group).frame(width: 220)
                ScrollView {
                    LazyVStack(spacing: 4) {
                        ForEach(channels) { ch in
                            Button { onPick(ch) } label: {
                                HStack(spacing: 10) {
                                    RemoteImage(url: ch.logo, maxPixel: 80).frame(width: 36, height: 26)
                                    Text(ch.name).lineLimit(1)
                                    Spacer()
                                    if let ep = store.nowNext[ch.id]?.first {
                                        Text(ep.title).font(.caption).foregroundStyle(Theme.textDim).lineLimit(1)
                                    }
                                }
                                .padding(.horizontal, 12).frame(height: 40)
                                .background(Theme.surface, in: RoundedRectangle(cornerRadius: 10))
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .onAppear { store.loadEPG(ch) }
                        }
                    }
                }
            }
        }
        .padding(22)
        .frame(width: 820, height: 600)
        .background(GlowBackground())
    }

    private var groups: [CategorySidebar.Item] {
        [.init(id: LiveStore.allId, name: "All channels", icon: "square.grid.2x2"),
         .init(id: LiveStore.favId, name: "Favorites", icon: "star.fill")]
        + store.visibleCategories.filter { !store.isLocked($0) }.map { .init(id: $0.id, name: $0.name) }
    }

    private var channels: [Channel] {
        let blocked = Set(store.categories.filter { AppSettings.shared.isHidden("live:" + $0.id) || store.isLocked($0) }.map(\.id))
        var list: [Channel]
        switch group {
        case LiveStore.allId: list = store.channels.filter { !blocked.contains($0.categoryId) }
        case LiveStore.favId:
            let locked = Set(store.categories.filter { store.isLocked($0) }.map(\.id))
            list = store.channels.filter { library.favorites.contains($0.id) && !locked.contains($0.categoryId) }
        default: list = store.channels.filter { $0.categoryId == group }
        }
        let q = query.trimmingCharacters(in: .whitespaces)
        if !q.isEmpty { list = list.filter { $0.name.localizedCaseInsensitiveContains(q) } }
        return list
    }
}
