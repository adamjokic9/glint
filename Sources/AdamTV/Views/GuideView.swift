import SwiftUI

/// TV guide: a timeline grid. Shows a 3-hour window that fits the screen; arrows move it an hour at a time.
struct GuideView: View {
    @ObservedObject var store: LiveStore
    @EnvironmentObject var library: Library
    @EnvironmentObject var settings: AppSettings
    /// Opens the Live TV screen with whatever is playing in the preview.
    var onOpenLive: () -> Void

    @State private var windowStart = GuideView.roundedNow()
    @State private var selected: Programme?
    @State private var toast: String?

    private var span: TimeInterval { Double(max(settings.guideHours, 1)) * 3600 }
    private let rowHeight: CGFloat = 58
    private let channelWidth: CGFloat = 200

    static func roundedNow() -> Date {
        let t = Date().timeIntervalSince1970
        return Date(timeIntervalSince1970: (t / 1800).rounded(.down) * 1800)
    }

    private static let day: DateFormatter = { let f = DateFormatter(); f.dateFormat = "EEEE d MMM"; return f }()

    var body: some View {
        let list = store.visible(favorites: library.favorites)
        VStack(spacing: 0) {
            header
            preview
                .frame(height: 210)
                .padding(.horizontal, 20).padding(.bottom, 14)
            HStack(alignment: .top, spacing: 14) {
            CategorySidebar(items: sidebarItems, selected: $store.selectedCategory,
                            onMove: { settings.moveCategory("live", in: store.categories, from: $0, to: $1) },
                            onShift: { settings.shiftCategory("live", in: store.categories, id: $0, step: $1) })
                .frame(width: 200)
                .padding(.leading, 20).padding(.bottom, 16)
            GeometryReader { geo in
                let gridWidth = geo.size.width - channelWidth
                let ppSec = gridWidth / span
                VStack(spacing: 0) {
                    ruler(width: gridWidth)
                    ScrollViewReader { proxy in
                        ScrollView {
                            LazyVStack(spacing: 1) {
                                ForEach(list) { ch in
                                    row(ch, ppSec: ppSec, width: gridWidth)
                                        .id(ch.id)
                                        .task { await loadSchedule(ch) }
                                }
                            }
                        }
                        .overlay(alignment: .topLeading) { nowLine(ppSec: ppSec) }
                        .onChange(of: store.selectedCategory) { _, _ in
                            // A new group starts at its first channel.
                            if let first = store.visible(favorites: library.favorites).first?.id {
                                proxy.scrollTo(first, anchor: .top)
                            }
                        }
                    }
                }
            }
            }
        }
        .padding(.top, 28)
        .onAppear { store.attachViewer() }
        .onDisappear { store.detachViewer() }
        .overlay(alignment: .bottom) { FavoriteToast(message: $toast) }
    }

    // MARK: Preview (fixed height, so the guide never changes size)

    private var preview: some View {
        HStack(spacing: 16) {
            ZStack {
                Color.black
                VideoSurface(player: store.player).opacity(store.current == nil ? 0 : 1)
                if store.current == nil {
                    VStack(spacing: 6) {
                        Image(systemName: "play.tv").font(.system(size: 28, weight: .light))
                        Text("Click a channel to preview it here").font(.caption)
                    }
                    .foregroundStyle(Theme.textDim)
                } else {
                    PreviewStatus(player: store.player)
                }
            }
            .aspectRatio(16/9, contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(Theme.stroke))
            .contentShape(Rectangle())
            .onTapGesture(count: 2) { if store.current != nil { withAnimation(.snappy) { store.fullScreen = true } } }
            .help("Double-click to watch full screen")

            infoPanel
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                .padding(16)
                .card(radius: 16)
        }
    }

    @ViewBuilder private var infoPanel: some View {
        let ch = store.current
        let prog = selected ?? ch.flatMap { store.nowNext[$0.id]?.first }
        VStack(alignment: .leading, spacing: 8) {
            if let ch {
                HStack(spacing: 10) {
                    RemoteImage(url: ch.logo, maxPixel: 80).frame(width: 40, height: 30)
                    Text(ch.name).font(.system(size: 13, weight: .semibold)).foregroundStyle(.white.opacity(0.75))
                    Spacer()
                    Button { onOpenLive() } label: {
                        Image(systemName: "tv").frame(width: 30, height: 30).card(radius: 9)
                    }
                    .buttonStyle(.plain)
                    .help("Open in Live TV")
                    Button { withAnimation(.snappy) { store.fullScreen = true } } label: {
                        Label("Full screen", systemImage: "arrow.up.left.and.arrow.down.right")
                            .font(.system(size: 12, weight: .bold))
                            .padding(.horizontal, 12).frame(height: 30)
                            .background(Theme.gradient, in: RoundedRectangle(cornerRadius: 9))
                    }
                    .buttonStyle(.plain)
                    Button { store.stop() } label: {
                        Image(systemName: "stop.fill").frame(width: 30, height: 30).card(radius: 9)
                    }
                    .buttonStyle(.plain)
                    .help("Stop preview")
                }
            }
            if let p = prog {
                Text("\(Fmt.time(p.start)) – \(Fmt.time(p.end))")
                    .font(.system(size: 11, weight: .heavy)).tracking(0.5).foregroundStyle(Theme.label)
                Text(p.title).font(.system(size: 18, weight: .bold)).lineLimit(1)
                if !p.description.isEmpty {
                    Text(p.description).font(.callout).foregroundStyle(Theme.textDim).lineLimit(3)
                }
            } else if ch == nil {
                Text("Pick a programme to see its details.").foregroundStyle(Theme.textDim)
            }
            Spacer(minLength: 0)
        }
    }

    private var sidebarItems: [CategorySidebar.Item] {
        [.init(id: LiveStore.allId, name: "All channels", icon: "square.grid.2x2"),
         .init(id: LiveStore.favId, name: "Favorites", icon: "star.fill")]
        + store.visibleCategories.map { .init(id: $0.id, name: $0.name, locked: store.isLocked($0)) }
    }

    private var header: some View {
        HStack(spacing: 12) {
            Text("TV Guide").font(.system(size: 30, weight: .heavy)).tracking(-0.5)
            Text(Self.day.string(from: windowStart)).foregroundStyle(Theme.textDim)
            Spacer()
            Button { windowStart -= 3600 } label: { Image(systemName: "chevron.left") }
                .keyboardShortcut(.leftArrow, modifiers: .command)
            Button("Now") { windowStart = Self.roundedNow() }
            Button { windowStart += 3600 } label: { Image(systemName: "chevron.right") }
                .keyboardShortcut(.rightArrow, modifiers: .command)
        }
        .padding(.horizontal, 20).padding(.bottom, 12)
    }

    private func ruler(width: CGFloat) -> some View {
        HStack(spacing: 0) {
            Color.clear.frame(width: channelWidth)
            ZStack(alignment: .leading) {
                let step: Double = span <= 3 * 3600 ? 1800 : 3600
                let n = Int(span / step)
                ForEach(0..<n, id: \.self) { i in
                    Text(Fmt.time(windowStart + Double(i) * step))
                        .font(.caption.monospacedDigit()).foregroundStyle(Theme.textDim)
                        .offset(x: CGFloat(i) * width / CGFloat(n) + 6)
                }
            }
            .frame(width: width, height: 24, alignment: .leading)
        }
        .frame(height: 24)   // Color.clear above is flexible; without this the time row ate half the grid
        .background(Theme.surface)
    }

    private func row(_ ch: Channel, ppSec: CGFloat, width: CGFloat) -> some View {
        let windowEnd = windowStart + span
        let progs = (schedules[ch.id] ?? []).filter { $0.end > windowStart && $0.start < windowEnd }
        return HStack(spacing: 0) {
            HStack(spacing: 8) {
                RemoteImage(url: ch.logo, maxPixel: 80).frame(width: 36, height: 26)
                Text(ch.name).lineLimit(1).font(.system(size: 12, weight: .medium))
                Spacer(minLength: 0)
                if library.isFavorite(ch.id) {
                    Image(systemName: "star.fill").font(.system(size: 9)).foregroundStyle(.yellow)
                }
            }
            .padding(.horizontal, 10)
            .frame(width: channelWidth, height: rowHeight)
            .background(Theme.surface)
            .contentShape(Rectangle())
            .onTapGesture { selected = nil; store.play(ch) }
            .onLongPressGesture(minimumDuration: 0.5) { toast = library.toggleFavoriteWithMessage(ch) }
            .contextMenu {
                Button(library.isFavorite(ch.id) ? "Remove from Favourites" : "Add to Favourites") {
                    toast = library.toggleFavoriteWithMessage(ch)
                }
            }

            ZStack(alignment: .leading) {
                if progs.isEmpty {
                    Text(schedules[ch.id] == nil ? "" : "No information")
                        .font(.caption).foregroundStyle(Theme.textDim).padding(.leading, 10)
                }
                ForEach(progs) { p in
                    let s = max(p.start, windowStart), e = min(p.end, windowEnd)
                    let live = p.start <= Date() && p.end > Date()
                    Button { selected = p; if live { store.play(ch) } } label: {
                        GuideCell(programme: p, live: live, selected: selected == p,
                                  width: max(CGFloat(e.timeIntervalSince(s)) * ppSec - 2, 2), height: rowHeight - 4)
                    }
                    .buttonStyle(.plain)
                    .offset(x: CGFloat(s.timeIntervalSince(windowStart)) * ppSec + 1)
                }
            }
            .frame(width: width, height: rowHeight, alignment: .leading)
            .clipped()
        }
    }

    private func nowLine(ppSec: CGFloat) -> some View {
        let x = CGFloat(Date().timeIntervalSince(windowStart)) * ppSec
        return Group {
            if x > 0, x < CGFloat(span) * ppSec {
                Rectangle().fill(Theme.cyan).frame(width: 2).shadow(color: Theme.cyan, radius: 4).offset(x: channelWidth + x)
                    .allowsHitTesting(false)
            }
        }
    }

    private func detail(_ p: Programme) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(p.title).font(.headline)
                Spacer()
                Button { selected = nil } label: { Image(systemName: "xmark") }.buttonStyle(.plain)
            }
            Text("\(Fmt.time(p.start)) – \(Fmt.time(p.end))").font(.caption).foregroundStyle(Theme.accent)
            if !p.description.isEmpty { Text(p.description).foregroundStyle(Theme.textDim).lineLimit(4) }
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Theme.surface)
    }

    private var schedules: [String: [Programme]] { store.schedules }
    private func loadSchedule(_ ch: Channel) async { await store.loadSchedule(ch) }
}

/// Buffering spinner, error and stream info over the guide preview.
private struct PreviewStatus: View {
    @ObservedObject var player: MPVPlayer

    var body: some View {
        ZStack {
            if player.buffering && player.error == nil { ProgressView().tint(.white) }
            if let e = player.error {
                Text(e).font(.caption).foregroundStyle(.white).multilineTextAlignment(.center).padding(8)
                    .background(.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 8)).padding(8)
            }
            VStack {
                HStack {
                    HStack(spacing: 5) {
                        Circle().fill(.white).frame(width: 6, height: 6)
                        Text("LIVE").font(.system(size: 10, weight: .heavy))
                    }
                    .padding(.horizontal, 7).padding(.vertical, 4)
                    .background(Color(red: 0.9, green: 0.28, blue: 0.3), in: RoundedRectangle(cornerRadius: 6))
                    Spacer()
                    if player.stats.hasVideo {
                        Text(player.stats.short).font(.system(size: 10, weight: .semibold).monospacedDigit())
                            .padding(.horizontal, 7).padding(.vertical, 4)
                            .background(.black.opacity(0.5), in: Capsule())
                    }
                }
                Spacer()
            }
            .foregroundStyle(.white)
            .padding(8)
        }
        .allowsHitTesting(false)
    }
}
