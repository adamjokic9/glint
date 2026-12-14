import SwiftUI

/// Scrollable list of groups shown to the left of the content in every section.
struct CategorySidebar: View {
    struct Item: Identifiable, Equatable {
        let id: String
        let name: String
        var count: Int? = nil
        var icon: String? = nil
        var locked = false
    }

    let items: [Item]
    @Binding var selected: String
    @EnvironmentObject var settings: AppSettings
    @State private var pending: String?

    var body: some View {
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
        }
        .card(radius: 18)
        .sheet(item: Binding(get: { pending.map { PendingID(id: $0) } }, set: { pending = $0?.id })) { p in
            PinSheet(title: "Enter PIN to open this group") { ok in
                if ok { settings.unlocked = true; selected = p.id }
                pending = nil
            }
        }
    }

    private struct PendingID: Identifiable { let id: String }

    private func row(_ item: Item) -> some View {
        let on = selected == item.id
        return Button {
            if item.locked { pending = item.id } else { selected = item.id }
        } label: {
            HStack(spacing: 8) {
                if let icon = item.icon {
                    Image(systemName: icon).font(.system(size: 11, weight: .semibold)).frame(width: 16)
                }
                Text(item.name).lineLimit(1).font(.system(size: 13, weight: on ? .bold : .medium))
                Spacer(minLength: 4)
                if item.locked {
                    Image(systemName: "lock.fill").font(.system(size: 10)).foregroundStyle(Theme.textDim)
                } else if let c = item.count {
                    Text("\(c)").font(.system(size: 11).monospacedDigit())
                        .foregroundStyle(on ? .white.opacity(0.85) : Theme.textDim)
                }
            }
            .padding(.horizontal, 10).padding(.vertical, 8)
            .foregroundStyle(on ? .white : .white.opacity(0.72))
            .background {
                if on {
                    RoundedRectangle(cornerRadius: 10).fill(Theme.gradient)
                        .shadow(color: Theme.violet.opacity(0.35), radius: 8, y: 3)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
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
