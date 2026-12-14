import SwiftUI

/// One line of text that, while `active`, slowly scrolls to show the whole thing if it doesn't fit,
/// then scrolls back. When inactive it truncates with "…" as usual.
struct MarqueeText: View {
    let text: String
    var font: Font = .system(size: 12)
    var active: Bool
    /// Points per second.
    var speed: Double = 28

    @State private var full: CGFloat = 0
    @State private var box: CGFloat = 0
    @State private var offset: CGFloat = 0

    private var overflow: CGFloat { full - box }
    private var scrolling: Bool { active && overflow > 1 && box > 0 }

    var body: some View {
        ZStack(alignment: .leading) {
            if scrolling {
                Text(text).font(font).lineLimit(1).fixedSize().offset(x: offset)
            } else {
                Text(text).font(font).lineLimit(1).truncationMode(.tail)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(alignment: .leading) {
            Text(text).font(font).lineLimit(1).fixedSize().hidden()
                .background(GeometryReader { g in Color.clear.preference(key: FullWidth.self, value: g.size.width) })
        }
        .background(GeometryReader { g in Color.clear.preference(key: BoxWidth.self, value: g.size.width) })
        .onPreferenceChange(FullWidth.self) { full = $0 }
        .onPreferenceChange(BoxWidth.self) { box = $0 }
        .clipped()
        .task(id: scrolling) { await run() }
    }

    private func run() async {
        guard scrolling else { offset = 0; return }
        let distance = overflow + 8
        let duration = Double(distance) / speed
        while !Task.isCancelled {
            try? await Task.sleep(for: .seconds(0.7))
            if Task.isCancelled { break }
            withAnimation(.linear(duration: duration)) { offset = -distance }
            try? await Task.sleep(for: .seconds(duration + 1.2))
            if Task.isCancelled { break }
            withAnimation(.linear(duration: duration)) { offset = 0 }
            try? await Task.sleep(for: .seconds(duration))
        }
    }

    private struct FullWidth: PreferenceKey {
        static let defaultValue: CGFloat = 0
        static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = max(value, nextValue()) }
    }
    private struct BoxWidth: PreferenceKey {
        static let defaultValue: CGFloat = 0
        static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = max(value, nextValue()) }
    }
}

/// A programme block in the TV guide. Hovering it (or selecting it) scrolls a cut-off title.
struct GuideCell: View {
    let programme: Programme
    let live: Bool
    let selected: Bool
    let width: CGFloat
    let height: CGFloat
    @State private var hovering = false

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            MarqueeText(text: programme.title, font: .system(size: 12, weight: live ? .semibold : .regular),
                        active: hovering || selected)
            Text("\(Fmt.time(programme.start)) – \(Fmt.time(programme.end))")
                .font(.system(size: 10)).foregroundStyle(Theme.textDim).lineLimit(1)
        }
        .padding(.horizontal, 8)
        .frame(width: width, height: height, alignment: .leading)
        .background(live ? AnyShapeStyle(Theme.gradientSoft) : AnyShapeStyle(Theme.surfaceHigh), in: RoundedRectangle(cornerRadius: 8))
        .overlay(RoundedRectangle(cornerRadius: 8).stroke(selected ? Theme.accent : (hovering ? Theme.stroke : .clear), lineWidth: selected ? 1.5 : 1))
        .contentShape(Rectangle())
        .onHover { hovering = $0 }
        .help(programme.title)
    }
}
