import SwiftUI
import AppKit

/// The app's colours. Users can pick a preset or their own colours (Settings > Appearance);
/// everything below is derived from four choices: background, two highlight colours and text.
struct Palette: Hashable {
    var background: String
    var highlight1: String
    var highlight2: String
    var text: String

    static let presets: [(name: String, palette: Palette)] = [
        ("Ocean", Palette(background: "070A18", highlight1: "5EE7FF", highlight2: "6D5BFF", text: "FFFFFF")),
        ("Sunset", Palette(background: "140A0E", highlight1: "FFB36B", highlight2: "FF4F8B", text: "FFFFFF")),
        ("Emerald", Palette(background: "06120E", highlight1: "4CF2B0", highlight2: "1E9BFF", text: "FFFFFF")),
        ("Crimson", Palette(background: "12070A", highlight1: "FF7A7A", highlight2: "C2183A", text: "FFFFFF")),
        ("Gold", Palette(background: "0F0D07", highlight1: "FFE08A", highlight2: "E0A526", text: "FFFFFF")),
        ("Violet", Palette(background: "0D0716", highlight1: "E59CFF", highlight2: "7B3CFF", text: "FFFFFF")),
        ("Mono", Palette(background: "0B0B0C", highlight1: "E6E6E6", highlight2: "8A8A8A", text: "FFFFFF")),
        ("Light", Palette(background: "EEF1F6", highlight1: "2D7BFF", highlight2: "7A4DFF", text: "10131A")),
    ]
    static let standard = presets[0].palette

    /// Read once per change; views redraw when AppSettings publishes the change.
    nonisolated(unsafe) static var current: Palette = load()

    static func load() -> Palette {
        let d = UserDefaults.standard
        let s = standard
        return Palette(background: d.string(forKey: "themeBackground") ?? s.background,
                       highlight1: d.string(forKey: "themeHighlight1") ?? s.highlight1,
                       highlight2: d.string(forKey: "themeHighlight2") ?? s.highlight2,
                       text: d.string(forKey: "themeText") ?? s.text)
    }

    var isLight: Bool { Color.luminance(background) > 0.5 }
}

extension Color {
    init(hex: String) {
        let v = UInt64(hex.trimmingCharacters(in: CharacterSet(charactersIn: "# ")), radix: 16) ?? 0xFFFFFF
        self.init(red: Double((v >> 16) & 0xFF) / 255, green: Double((v >> 8) & 0xFF) / 255, blue: Double(v & 0xFF) / 255)
    }

    /// "RRGGBB" for this colour (sRGB).
    var hex: String {
        let c = NSColor(self).usingColorSpace(.sRGB) ?? .white
        return String(format: "%02X%02X%02X", Int(round(c.redComponent * 255)), Int(round(c.greenComponent * 255)),
                      Int(round(c.blueComponent * 255)))
    }

    static func luminance(_ hex: String) -> Double {
        let v = UInt64(hex, radix: 16) ?? 0
        let r = Double((v >> 16) & 0xFF) / 255, g = Double((v >> 8) & 0xFF) / 255, b = Double(v & 0xFF) / 255
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }
}

/// App colours, built from the current palette.
enum Theme {
    private static var p: Palette { Palette.current }
    static var background: Color { Color(hex: p.background) }
    static var text: Color { Color(hex: p.text) }
    static var surface: Color { text.opacity(p.isLight ? 0.06 : 0.045) }
    static var surfaceHigh: Color { text.opacity(p.isLight ? 0.1 : 0.08) }
    static var stroke: Color { text.opacity(p.isLight ? 0.12 : 0.08) }
    /// First highlight colour (was cyan in the original look).
    static var cyan: Color { Color(hex: p.highlight1) }
    /// Second highlight colour (was violet).
    static var violet: Color { Color(hex: p.highlight2) }
    static var accent: Color { cyan }
    static var accentSoft: Color { violet.opacity(0.22) }
    static var textDim: Color { text.opacity(0.58) }
    static var label: Color { cyan }

    static var gradient: LinearGradient {
        LinearGradient(colors: [cyan, violet], startPoint: .topLeading, endPoint: .bottomTrailing)
    }
    static var gradientSoft: LinearGradient {
        LinearGradient(colors: [cyan.opacity(0.18), violet.opacity(0.28)], startPoint: .topLeading, endPoint: .bottomTrailing)
    }
}

/// Navy backdrop with two soft color glows, used behind every screen.
struct GlowBackground: View {
    var body: some View {
        ZStack {
            Theme.background
            RadialGradient(colors: [Theme.violet.opacity(Palette.current.isLight ? 0.18 : 0.33), .clear], center: UnitPoint(x: 0.85, y: -0.1),
                           startRadius: 0, endRadius: 700)
            RadialGradient(colors: [Theme.cyan.opacity(0.14), .clear], center: UnitPoint(x: 0.1, y: 1.1),
                           startRadius: 0, endRadius: 650)
        }
        .ignoresSafeArea()
    }
}

/// Rounded translucent card.
struct Card: ViewModifier {
    var radius: CGFloat = 16
    var highlighted = false

    func body(content: Content) -> some View {
        content
            .background {
                RoundedRectangle(cornerRadius: radius)
                    .fill(highlighted ? AnyShapeStyle(Theme.gradientSoft) : AnyShapeStyle(Theme.surface))
            }
            .overlay {
                RoundedRectangle(cornerRadius: radius)
                    .stroke(highlighted ? Theme.violet.opacity(0.55) : Theme.stroke, lineWidth: 1)
            }
    }
}

extension View {
    func card(radius: CGFloat = 16, highlighted: Bool = false) -> some View {
        modifier(Card(radius: radius, highlighted: highlighted))
    }
}

/// Pill-shaped category chip. Selected chip is solid white.
struct Chip: View {
    let title: String
    let selected: Bool
    var action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 13, weight: selected ? .bold : .medium))
                .lineLimit(1)
                .padding(.horizontal, 14).padding(.vertical, 8)
                .foregroundStyle(selected ? Theme.background : Theme.text.opacity(0.75))
                .background(selected ? AnyShapeStyle(Theme.text) : AnyShapeStyle(Theme.surfaceHigh), in: Capsule())
                .overlay(Capsule().stroke(Theme.stroke, lineWidth: selected ? 0 : 1))
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}

/// Search field in the Modern style.
struct SearchField: View {
    let placeholder: String
    @Binding var text: String

    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass").foregroundStyle(Theme.textDim)
            TextField(placeholder, text: $text).textFieldStyle(.plain)
            if !text.isEmpty {
                Button { text = "" } label: { Image(systemName: "xmark.circle.fill").foregroundStyle(Theme.textDim) }
                    .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 14).frame(height: 40)
        .card(radius: 12)
    }
}

/// Gradient progress line.
struct GradientBar: View {
    let value: Double
    var height: CGFloat = 3

    var body: some View {
        GeometryReader { g in
            ZStack(alignment: .leading) {
                Capsule().fill(Theme.text.opacity(0.1))
                Capsule().fill(Theme.gradient).frame(width: g.size.width * min(max(value, 0), 1))
            }
        }
        .frame(height: height)
    }
}
