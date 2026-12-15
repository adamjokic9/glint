import SwiftUI
import UniformTypeIdentifiers

/// Scrollable list of groups shown to the left of the content in every section.
/// When `onMove` is set, groups can be reordered: drag a group onto another, or long-press
/// to turn on reorder mode (grip handles, Move up/down), then press Done.
struct CategorySidebar: View {
    struct Item: Identifiable, Equatable {
        let id: String
        let name: String
        var count: Int? = nil
        var icon: String? = nil
        /// A picture shown instead of the icon (league logos in Sports).
        var imageURL: String? = nil
        var locked = false
        /// Number of games live right now (Sports); shown as a red badge.
        var live: Int? = nil
        /// Fixed entries such as All and Favorites stay at the top.
        var movable: Bool { icon == nil }
    }

    let items: [Item]
    @Binding var selected: String
    /// Move group `from` to where group `to` is.
    var onMove: ((String, String) -> Void)? = nil
    /// Move a group by a number of places (Move up / down in the right-click menu).
    var onShift: ((String, Int) -> Void)? = nil
    /// Resting the pointer on a group for a moment switches to it (Live TV Guide), like the Fire Stick.
    var hoverSelects = false
    @State private var hoverTask: Task<Void, Never>?
    @EnvironmentObject var settings: AppSettings
    @State private var pending: String?
    @State private var follow: String?
    @State private var reordering = false
    @State private var dragging: String?

    private var canReorder: Bool { onMove != nil }

    var body: some View {
        list
            .card(radius: 18)
            .sheet(item: Binding(get: { pending.map { PendingID(id: $0) } }, set: { pending = $0?.id })) { p in
                PinSheet(title: "Enter PIN to open this group") { ok in
                    if ok { settings.unlocked = true; selected = p.id }
                    pending = nil
                }
            }
    }

    private var list: some View {
        VStack(spacing: 0) {
            if reordering {
                HStack {
                    Text("Drag to reorder").font(.caption.weight(.semibold)).foregroundStyle(Theme.textDim)
                    Spacer()
                    Button("Done") { dragging = nil; withAnimation { reordering = false } }
                        .buttonStyle(.plain).font(.caption.weight(.bold))
                        .padding(.horizontal, 10).padding(.vertical, 4)
                        .background(Theme.gradient, in: Capsule())
                        .keyboardShortcut(.cancelAction)
                }
                .padding(.horizontal, 14).padding(.top, 10)
            }
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 3) {
                        ForEach(items) { item in
                            row(item).id(item.id)
                        }
                    }
                    .padding(8)
                }
                .scrollIndicators(.never)
                .onAppear { proxy.scrollTo(selected, anchor: .center) }
                .onChange(of: follow) { _, id in
                    // Keep a group that was just moved on screen.
                    guard let id else { return }
                    DispatchQueue.main.async {
                        withAnimation(.easeInOut(duration: 0.15)) { proxy.scrollTo(id, anchor: .center) }
                        follow = nil
                    }
                }
            }
        }
    }

    private struct PendingID: Identifiable { let id: String }

    @ViewBuilder private func row(_ item: Item) -> some View {
        let base = label(item)
            .contentShape(Rectangle())
            .onHover { inside in
                guard hoverSelects else { return }
                hoverTask?.cancel()
                guard inside, !item.locked, !reordering, selected != item.id else { return }
                hoverTask = Task {
                    try? await Task.sleep(for: .milliseconds(220))
                    if !Task.isCancelled { selected = item.id }
                }
            }
            .onTapGesture {
                if reordering { return }
                if item.locked { pending = item.id } else { selected = item.id }
            }
        if canReorder && item.movable {
            base
                .onLongPressGesture(minimumDuration: 0.45) {
                    dragging = nil
                    withAnimation(.spring(duration: 0.25)) { reordering = true }
                }
                .onDrag {
                    dragging = item.id
                    return NSItemProvider(object: item.id as NSString)
                }
                .onDrop(of: [.text], delegate: GroupDrop(target: item.id, dragging: $dragging) { from, to in
                    withAnimation(.easeInOut(duration: 0.18)) { onMove?(from, to) }
                })
                .contextMenu {
                    Button("Move up") { onShift?(item.id, -1); follow = item.id }
                    Button("Move down") { onShift?(item.id, 1); follow = item.id }
                    Divider()
                    Button("Move to top") { onShift?(item.id, -100_000); follow = item.id }
                    Button("Move to bottom") { onShift?(item.id, 100_000); follow = item.id }
                    Divider()
                    Button("Reorder groups…") { withAnimation { reordering = true } }
                }
        } else {
            base
        }
    }

    private func label(_ item: Item) -> some View {
        let on = selected == item.id && !reordering
        let lifted = reordering && dragging == item.id
        return HStack(spacing: 8) {
            if reordering && item.movable {
                Image(systemName: "line.3.horizontal").font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(Theme.accent).frame(width: 16)
            } else if let url = item.imageURL {
                RemoteImage(url: url, maxPixel: 48).frame(width: 16, height: 16)
            } else if let icon = item.icon {
                Image(systemName: icon).font(.system(size: 11, weight: .semibold)).frame(width: 16)
            }
            Text(item.name).lineLimit(1).font(.system(size: 13, weight: on ? .bold : .medium))
            Spacer(minLength: 4)
            if let n = item.live, n > 0 {
                HStack(spacing: 3) {
                    Circle().fill(on ? Color.white : LiveDot.red).frame(width: 5, height: 5)
                    Text("\(n)").font(.system(size: 10, weight: .bold).monospacedDigit())
                }
                .foregroundStyle(on ? Color.white : LiveDot.red)
                .padding(.horizontal, 5).padding(.vertical, 2)
                .background((on ? Color.black.opacity(0.2) : LiveDot.red.opacity(0.15)), in: Capsule())
            }
            if item.locked {
                Image(systemName: "lock.fill").font(.system(size: 10)).foregroundStyle(Theme.textDim)
            } else if let c = item.count, !reordering {
                Text("\(c)").font(.system(size: 11).monospacedDigit())
                    .foregroundStyle(on ? .white.opacity(0.85) : Theme.textDim)
            }
        }
        .padding(.horizontal, 10).padding(.vertical, 8)
        .foregroundStyle(on ? Color.white : Theme.text.opacity(reordering && !item.movable ? 0.4 : 0.72))
        .background {
            if on {
                RoundedRectangle(cornerRadius: 10).fill(Theme.gradient)
                    .shadow(color: Theme.violet.opacity(0.35), radius: 8, y: 3)
            } else if reordering && item.movable {
                RoundedRectangle(cornerRadius: 10).fill(Theme.text.opacity(lifted ? 0.14 : 0.05))
                    .overlay(RoundedRectangle(cornerRadius: 10).stroke(Theme.stroke))
            }
        }
        .opacity(lifted ? 0.6 : 1)
    }
}

/// Moves the dragged group live as it passes over other groups.
private struct GroupDrop: DropDelegate {
    let target: String
    @Binding var dragging: String?
    let move: (String, String) -> Void

    func dropEntered(info: DropInfo) {
        guard let from = dragging, from != target else { return }
        move(from, target)
    }
    func dropUpdated(info: DropInfo) -> DropProposal? { DropProposal(operation: .move) }
    func performDrop(info: DropInfo) -> Bool { dragging = nil; return true }
}

/// Four-digit PIN entry used by parental control.
struct PinSheet: View {
    let title: String
    var verify = true
    var onPin: ((String) -> Void)? = nil
    var onDone: (Bool) -> Void
    @EnvironmentObject var settings: AppSettings
    @State private var pin = ""
    @State private var wrong = false

    var body: some View {
        VStack(spacing: 16) {
            Image(systemName: "lock.fill").font(.system(size: 28)).foregroundStyle(Theme.gradient)
            Text(title).font(.headline)
            SecureField("PIN", text: $pin)
                .textFieldStyle(.plain)
                .multilineTextAlignment(.center)
                .font(.system(size: 22, weight: .semibold).monospacedDigit())
                .frame(width: 160, height: 44)
                .card(radius: 12)
                .onSubmit(submit)
                .onChange(of: pin) { _, v in
                    pin = String(v.filter(\.isNumber).prefix(8)); wrong = false
                }
            if wrong { Text("Wrong PIN").font(.caption).foregroundStyle(.red) }
            HStack {
                Button("Cancel") { onDone(false) }.keyboardShortcut(.cancelAction)
                Button("OK", action: submit).keyboardShortcut(.defaultAction).disabled(pin.count < 4)
            }
        }
        .padding(28)
        .frame(width: 320)
        .background(GlowBackground())
    }

    private func submit() {
        guard pin.count >= 4 else { return }
        if !verify || settings.check(pin) { onPin?(pin); onDone(true) } else { wrong = true; pin = "" }
    }
}

/// Brief confirmation at the bottom of the screen (e.g. after a long-press adds a favourite).
struct FavoriteToast: View {
    @Binding var message: String?

    var body: some View {
        Group {
            if let message {
                Text(message)
                    .font(.system(size: 13, weight: .semibold)).lineLimit(1)
                    .padding(.horizontal, 16).padding(.vertical, 10)
                    .background(.ultraThinMaterial, in: Capsule())
                    .overlay(Capsule().stroke(Theme.stroke))
                    .shadow(color: .black.opacity(0.4), radius: 12, y: 6)
                    .padding(.bottom, 28)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                    .task(id: message) {
                        try? await Task.sleep(for: .seconds(1.8))
                        withAnimation(.easeOut(duration: 0.2)) { self.message = nil }
                    }
            }
        }
        .animation(.snappy(duration: 0.25), value: message)
        .allowsHitTesting(false)
    }
}
