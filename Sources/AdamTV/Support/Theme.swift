import SwiftUI

/// "Modern" look: deep navy, soft cyan-to-violet glows, rounded glassy cards.
enum Theme {
    static let background = Color(red: 0.027, green: 0.039, blue: 0.094)      // #070A18
    static let surface = Color.white.opacity(0.045)
    static let surfaceHigh = Color.white.opacity(0.08)
    static let stroke = Color.white.opacity(0.08)
    static let cyan = Color(red: 0.37, green: 0.91, blue: 1.0)                 // #5EE7FF
    static let violet = Color(red: 0.43, green: 0.36, blue: 1.0)               // #6D5BFF
    static let accent = Color(red: 0.50, green: 0.72, blue: 1.0)
    static let accentSoft = Color(red: 0.43, green: 0.36, blue: 1.0).opacity(0.22)
    static let textDim = Color.white.opacity(0.55)
    static let label = Color(red: 0.50, green: 0.85, blue: 1.0)                // small caps labels

    static let gradient = LinearGradient(colors: [cyan, violet], startPoint: .topLeading, endPoint: .bottomTrailing)
    static let gradientSoft = LinearGradient(colors: [cyan.opacity(0.18), violet.opacity(0.28)],
                                             startPoint: .topLeading, endPoint: .bottomTrailing)
}

/// Navy backdrop with two soft color glows, used behind every screen.
struct GlowBackground: View {
    var body: some View {
        ZStack {
            Theme.background
            RadialGradient(colors: [Theme.violet.opacity(0.33), .clear], center: UnitPoint(x: 0.85, y: -0.1),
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
                .foregroundStyle(selected ? Color(red: 0.04, green: 0.05, blue: 0.12) : .white.opacity(0.75))
                .background(selected ? AnyShapeStyle(Color.white) : AnyShapeStyle(Theme.surfaceHigh), in: Capsule())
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
                Capsule().fill(Color.white.opacity(0.1))
                Capsule().fill(Theme.gradient).frame(width: g.size.width * min(max(value, 0), 1))
            }
        }
        .frame(height: height)
    }
}
