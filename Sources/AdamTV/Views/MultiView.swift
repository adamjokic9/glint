import SwiftUI

/// How two Multiview screens share the picture.
enum MultiSize: String, CaseIterable {
    case equal, larger, full

    var title: String {
        switch self { case .equal: return "Equal"; case .larger: return "Larger"; case .full: return "Full screen + small" }
    }

    static let spotNames = ["Top left", "Top middle", "Top right", "Bottom left", "Bottom middle", "Bottom right"]

    /// The small screen's place on the full one: 0-2 along the top, 3-5 along the bottom.
    static func smallRect(_ spot: Int, in s: CGSize) -> CGRect {
        let w = s.width * 0.28, h = min(w * 9 / 16, s.height * 0.28)
        let x = [s.width * 0.02, (s.width - w) / 2, s.width * 0.98 - w][min(max(spot, 0), 5) % 3]
        return CGRect(x: x, y: spot < 3 ? s.height * 0.03 : s.height * 0.97 - h, width: w, height: h)
    }

    /// The big and the small screen's places.
    func rects(spot: Int, in s: CGSize) -> (big: CGRect, small: CGRect) {
        switch self {
        case .equal:
            return (CGRect(x: 0, y: 0, width: s.width / 2, height: s.height),
                    CGRect(x: s.width / 2, y: 0, width: s.width / 2, height: s.height))
        case .larger:
            // The small one rests right under the big one, also when the display isn't 16:9.
            let bw = s.width * 0.7, bh = min(bw * 9 / 16, s.height * 0.7)
            let sw = s.width * 0.3, sh = min(sw * 9 / 16, s.height * 0.3)
            let top = (s.height - bh - sh) / 2
            return (CGRect(x: (s.width - bw) / 2, y: top, width: bw, height: bh),
                    CGRect(x: (s.width - sw) / 2, y: top + bh, width: sw, height: sh))
        case .full:
            return (CGRect(origin: .zero, size: s), Self.smallRect(spot, in: s))
        }
    }
}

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
    /// Only used while there are exactly two screens.
    @Published private(set) var size = MultiSize.equal
    /// The larger of the two.
    @Published private(set) var big: UUID?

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
        size = .equal
        if audio == nil { audio = tile.id }
        p.load(api.liveURL(ch), live: true)
        applyAudio()
    }

    func remove(_ id: UUID) {
        guard let i = tiles.firstIndex(where: { $0.id == id }) else { return }
        let t = tiles.remove(at: i)
        size = .equal
        release(t.player)
        if audio == id { audio = tiles.first?.id }
        applyAudio()
    }

    func listen(_ id: UUID) { audio = id; applyAudio() }

    /// Gives `id` this size. From the buttons at the top (no id) the big screen stays the big one;
    /// coming from Equal it's the one you're listening to.
    func resize(_ s: MultiSize, _ id: UUID? = nil) {
        if let id { big = id } else if size == .equal || !tiles.contains(where: { $0.id == big }) { big = audio }
        size = s
    }

    private func applyAudio() {
        for t in tiles { t.player.prop("mute", t.id == audio ? "no" : "yes") }
    }

    func stopAll() {
        for t in tiles { release(t.player) }
        tiles = []
        size = .equal
        big = nil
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
    @EnvironmentObject var settings: AppSettings
    @FocusState private var focused: Bool
    @State private var chrome = true
    @State private var overChrome = false
    @State private var spotsOpen = false
    @State private var hideTask: Task<Void, Never>?

    var body: some View {
        let tiles = model.tiles
        GeometryReader { geo in
            // One layout for every arrangement: a screen that moves or changes size keeps its video view.
            ZStack(alignment: .topLeading) {
                ForEach(Array(tiles.enumerated()), id: \.element.id) { i, t in
                    let r = place(i, in: geo.size)
                    tile(t).frame(width: r.width, height: r.height).offset(x: r.minX, y: r.minY)
                        .zIndex(isSmall(t) ? 1 : 0)
                }
                if tiles.isEmpty || tiles.count == 3 {
                    let r = place(tiles.count, in: geo.size)
                    addCell.frame(width: r.width, height: r.height).offset(x: r.minX, y: r.minY)
                }
            }
            .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading)
        }
        .background(Color.black)
        .ignoresSafeArea()
        .overlay(alignment: .top) {
            if chrome || tiles.isEmpty { controls.transition(.opacity) }
        }
        .animation(.easeOut(duration: 0.2), value: chrome)
        .onContinuousHover { phase in if case .active = phase { poke() } }
        .onChange(of: model.size) { _, s in if s != .full { spotsOpen = false } }
        .onDisappear { hideTask?.cancel() }
        .focusable()
        .focusEffectDisabled()
        .focused($focused)
        .onAppear { focused = true; poke() }
        .onKeyPress(.escape) {
            if spotsOpen { spotsOpen = false } else { onExit() }
            return .handled
        }
    }

    // MARK: Where the screens go

    private func isSmall(_ t: MultiViewModel.Tile) -> Bool {
        model.tiles.count == 2 && model.size == .full && t.id != model.big
    }

    private func place(_ i: Int, in s: CGSize) -> CGRect {
        let tiles = model.tiles
        if tiles.count <= 1 { return CGRect(origin: .zero, size: s) }
        if tiles.count == 2 {
            let r = model.size.rects(spot: settings.multiSmallSpot, in: s)
            if model.size == .equal { return i == 0 ? r.big : r.small }
            return tiles[i].id == model.big ? r.big : r.small
        }
        return CGRect(x: CGFloat(i % 2) * s.width / 2, y: CGFloat(i / 2) * s.height / 2, width: s.width / 2, height: s.height / 2)
    }

    // MARK: Buttons at the top (hidden while the mouse is still)

    private func poke() {
        chrome = true
        hideTask?.cancel()
        hideTask = Task {
            try? await Task.sleep(for: .seconds(3))
            if !Task.isCancelled && !overChrome && !spotsOpen { chrome = false }
        }
    }

    private var controls: some View {
        ZStack(alignment: .top) {
            HStack {
                pill("Back to guide", "chevron.left", action: onExit)
                Spacer()
                if model.tiles.count == 1 || model.tiles.count == 2 { pill("Add screen", "plus") { onPick(.add) } }
            }
            if model.tiles.count == 2 {
                VStack(spacing: 8) {
                    sizeButtons
                    if spotsOpen { spotGrid }
                }
            }
        }
        .padding(14)
        .onHover { overChrome = $0; if !$0 { poke() } }
    }

    private func pill(_ title: String, _ icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: icon).font(.system(size: 12, weight: .semibold))
                .foregroundStyle(.white)
                .padding(.horizontal, 10).padding(.vertical, 6)
                .background(.black.opacity(0.55), in: Capsule())
        }
        .buttonStyle(.plain)
    }

    private var sizeButtons: some View {
        HStack(spacing: 4) {
            ForEach(MultiSize.allCases, id: \.self) { s in
                let on = s == model.size
                Button {
                    if s == .full { spotsOpen = on ? !spotsOpen : true }
                    model.resize(s)
                } label: {
                    HStack(spacing: 7) {
                        SizeIcon(size: s)
                        Text(s == .full ? "Full + small" : s.title)
                        if s == .full { Image(systemName: "chevron.down").font(.system(size: 9, weight: .bold)) }
                    }
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(.white.opacity(on ? 1 : 0.75))
                    .padding(.horizontal, 10).padding(.vertical, 6)
                    .background { if on { RoundedRectangle(cornerRadius: 8).fill(Theme.gradient) } }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(4)
        .background(.black.opacity(0.7), in: RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).stroke(.white.opacity(0.18), lineWidth: 1))
    }

    private var spotGrid: some View {
        let cell = CGSize(width: 76, height: 43)
        return VStack(spacing: 8) {
            ForEach(0..<2, id: \.self) { row in
                HStack(spacing: 8) {
                    ForEach(row * 3..<row * 3 + 3, id: \.self) { i in
                        let on = i == settings.multiSmallSpot
                        let r = MultiSize.smallRect(i, in: cell)
                        Button { settings.multiSmallSpot = i; spotsOpen = false; poke() } label: {
                            ZStack(alignment: .topLeading) {
                                RoundedRectangle(cornerRadius: 7).fill(.white.opacity(0.1))
                                if on { RoundedRectangle(cornerRadius: 7).fill(Theme.gradient) }
                                RoundedRectangle(cornerRadius: 2).fill(.white.opacity(on ? 1 : 0.6))
                                    .frame(width: r.width, height: r.height).offset(x: r.minX, y: r.minY)
                            }
                            .frame(width: cell.width, height: cell.height)
                            .overlay(RoundedRectangle(cornerRadius: 7).stroke(.white.opacity(on ? 0.9 : 0.2), lineWidth: on ? 2 : 1))
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .help(MultiSize.spotNames[i])
                        .accessibilityLabel(MultiSize.spotNames[i])
                    }
                }
            }
        }
        .padding(12)
        .background(.black.opacity(0.8), in: RoundedRectangle(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(.white.opacity(0.18), lineWidth: 1))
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
        let small = isSmall(t)
        // Keep the big screen's name out from under the small one.
        let nameRight = model.tiles.count == 2 && model.size == .full && !small && settings.multiSmallSpot == 3
        return ZStack(alignment: nameRight ? .bottomTrailing : .bottomLeading) {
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
        .overlay(Rectangle().stroke(hasAudio ? Theme.accent : Color.white.opacity(small ? 0.8 : 0.15), lineWidth: hasAudio || small ? 2 : 0.5))
        .contentShape(Rectangle())
        .onTapGesture(count: 2) { fullScreen(t) }
        .onTapGesture { model.listen(t.id) }
        .onLongPressGesture(minimumDuration: 0.5) { model.listen(t.id) }
        .contextMenu {
            Button("Listen to this screen") { model.listen(t.id) }
            if model.tiles.count == 2 {
                Section("Size of this screen") {
                    ForEach(MultiSize.allCases, id: \.self) { s in
                        Button { model.resize(s, t.id) } label: {
                            if s == model.size && (s == .equal || t.id == model.big) { Label(s.title, systemImage: "checkmark") }
                            else { Text(s.title) }
                        }
                    }
                }
                if model.size == .full {
                    Picker("Move small screen", selection: $settings.multiSmallSpot) {
                        ForEach(0..<6, id: \.self) { Text(MultiSize.spotNames[$0]).tag($0) }
                    }
                }
                Divider()
            }
            Button("Change channel…") { onPick(.change(t.id)) }
            if model.tiles.count < MultiViewModel.maxTiles { Button("Add screen…") { onPick(.add) } }
            Button("Watch only this channel") { fullScreen(t) }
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

/// A tiny drawing of the two pictures in this size.
private struct SizeIcon: View {
    let size: MultiSize

    var body: some View {
        let s = CGSize(width: 26, height: 15)
        var (big, small) = size.rects(spot: 4, in: s)
        if size == .equal {
            // Side by side, each picture is only half as tall as its screen.
            big = big.insetBy(dx: 0, dy: s.height / 4)
            small = small.insetBy(dx: 0, dy: s.height / 4)
        }
        return ZStack(alignment: .topLeading) {
            box(big, .white)
            box(small, size == .full ? .black : .white)
        }
        .frame(width: s.width, height: s.height, alignment: .topLeading)
    }

    private func box(_ r: CGRect, _ c: Color) -> some View {
        Rectangle().fill(c).frame(width: r.width - 1, height: r.height - 1).offset(x: r.minX + 0.5, y: r.minY + 0.5)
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
