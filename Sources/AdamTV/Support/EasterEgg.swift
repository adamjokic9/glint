import SwiftUI
import AppKit
import AVFoundation

/// Hidden easter egg: ↑ ↑ ↓ ↓ ← → ← → anywhere in the app shows a photo popup.
/// Arrow keys still reach the app as usual; we only watch them go by.
@MainActor
final class EasterEgg: ObservableObject {
    @Published var showing = false {
        didSet {
            guard showing != oldValue else { return }
            if showing { player?.currentTime = 0; player?.play() } else { player?.stop() }
        }
    }
    // Short wild-west jingle (William Tell galop, public domain, synthesized for the app).
    private lazy var player: AVAudioPlayer? = Bundle.main.url(forResource: "egg", withExtension: "m4a").flatMap { try? AVAudioPlayer(contentsOf: $0) }
    private var monitor: Any?
    private var recent: [UInt16] = []
    // macOS key codes: up 126, down 125, left 123, right 124.
    private static let combo: [UInt16] = [126, 126, 125, 125, 123, 124, 123, 124]

    func start() {
        guard monitor == nil else { return }
        monitor = NSEvent.addLocalMonitorForEvents(matching: .keyDown) { [weak self] e in
            guard let self else { return e }
            if self.showing {
                // Esc closes the popup and goes no further.
                if e.keyCode == 53 { self.showing = false; return nil }
                return e
            }
            guard !e.isARepeat else { return e }
            self.recent.append(e.keyCode)
            if self.recent.count > Self.combo.count { self.recent.removeFirst(self.recent.count - Self.combo.count) }
            if self.recent == Self.combo { self.recent = []; self.showing = true }
            return e
        }
    }

    static let image: NSImage? = Bundle.main.url(forResource: "egg", withExtension: "jpg").flatMap { NSImage(contentsOf: $0) }
}

struct EasterEggPopup: View {
    @ObservedObject var egg: EasterEgg

    var body: some View {
        if egg.showing {
            ZStack {
                Color.black.opacity(0.62).background(.ultraThinMaterial).ignoresSafeArea()
                VStack(spacing: 10) {
                    if let img = EasterEgg.image {
                        Image(nsImage: img).resizable().aspectRatio(contentMode: .fit)
                            .clipShape(RoundedRectangle(cornerRadius: 14))
                    }
                    Text("Don't type that code in again partner")
                        .font(.system(size: 18, weight: .bold))
                        .multilineTextAlignment(.center)
                        .foregroundStyle(LinearGradient(colors: [Color(red: 0.13, green: 0.83, blue: 0.93), Color(red: 0.65, green: 0.55, blue: 0.98)], startPoint: .leading, endPoint: .trailing))
                    Text("Click or press Esc to close").font(.system(size: 11)).foregroundStyle(.white.opacity(0.5))
                }
                .padding(14)
                .frame(width: 300)
                .background(RoundedRectangle(cornerRadius: 22).fill(Color(red: 0.08, green: 0.10, blue: 0.23).opacity(0.94)))
                .overlay(RoundedRectangle(cornerRadius: 22).stroke(Color(red: 0.55, green: 0.36, blue: 0.96).opacity(0.6), lineWidth: 1.5))
                .shadow(color: Color(red: 0.13, green: 0.83, blue: 0.93).opacity(0.25), radius: 30)
            }
            .contentShape(Rectangle())
            .onTapGesture { egg.showing = false }
            .transition(.opacity.combined(with: .scale(scale: 0.96)))
        }
    }
}
