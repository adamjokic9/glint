import SwiftUI

/// TV guide: a timeline grid. Shows a 3-hour window that fits the screen; arrows move it an hour at a time.
struct GuideView: View {
    @ObservedObject var store: LiveStore
    @EnvironmentObject var library: Library
    @EnvironmentObject var settings: AppSettings
    var onPlay: (Channel) -> Void

    @State private var windowStart = GuideView.roundedNow()
    @State private var schedules: [String: [Programme]] = [:]
    @State private var selected: Programme?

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
            HStack(alignment: .top, spacing: 14) {
            CategorySidebar(items: sidebarItems, selected: $store.selectedCategory)
                .frame(width: 200)
                .padding(.leading, 20).padding(.bottom, 16)
            GeometryReader { geo in
                let gridWidth = geo.size.width - channelWidth
                let ppSec = gridWidth / span
                VStack(spacing: 0) {
                    ruler(width: gridWidth)
                    ScrollView {
                        LazyVStack(spacing: 1) {
                            ForEach(list) { ch in
                                row(ch, ppSec: ppSec, width: gridWidth)
                                    .task { await loadSchedule(ch) }
                            }
                        }
                    }
                    .overlay(alignment: .topLeading) { nowLine(ppSec: ppSec) }
                }
            }
            }
            if let p = selected { detail(p) }
        }
        .padding(.top, 28)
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
        .background(Theme.surface)
    }

    private func row(_ ch: Channel, ppSec: CGFloat, width: CGFloat) -> some View {
        let windowEnd = windowStart + span
        let progs = (schedules[ch.id] ?? []).filter { $0.end > windowStart && $0.start < windowEnd }
        return HStack(spacing: 0) {
            Button { onPlay(ch) } label: {
                HStack(spacing: 8) {
                    RemoteImage(url: ch.logo, maxPixel: 80).frame(width: 36, height: 26)
                    Text(ch.name).lineLimit(1).font(.system(size: 12, weight: .medium))
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 10)
                .frame(width: channelWidth, height: rowHeight)
                .background(Theme.surface)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            ZStack(alignment: .leading) {
                if progs.isEmpty {
                    Text(schedules[ch.id] == nil ? "" : "No information")
                        .font(.caption).foregroundStyle(Theme.textDim).padding(.leading, 10)
                }
                ForEach(progs) { p in
                    let s = max(p.start, windowStart), e = min(p.end, windowEnd)
                    let live = p.start <= Date() && p.end > Date()
                    Button { selected = p; if live { onPlay(ch) } } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(p.title).lineLimit(1).font(.system(size: 12, weight: live ? .semibold : .regular))
                            Text("\(Fmt.time(p.start)) – \(Fmt.time(p.end))")
                                .font(.system(size: 10)).foregroundStyle(Theme.textDim)
                        }
                        .padding(.horizontal, 8)
                        .frame(width: max(CGFloat(e.timeIntervalSince(s)) * ppSec - 2, 2), height: rowHeight - 4, alignment: .leading)
                        .background(live ? AnyShapeStyle(Theme.gradientSoft) : AnyShapeStyle(Theme.surfaceHigh), in: RoundedRectangle(cornerRadius: 8))
                        .overlay(RoundedRectangle(cornerRadius: 6).stroke(selected == p ? Theme.accent : .clear, lineWidth: 1.5))
                        .contentShape(Rectangle())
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

    private func loadSchedule(_ ch: Channel) async {
        guard schedules[ch.id] == nil else { return }
        schedules[ch.id] = await store.guide(for: ch)
    }
}
