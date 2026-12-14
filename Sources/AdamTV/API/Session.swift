import Foundation
import SwiftUI

@MainActor
final class Session: ObservableObject {
    @Published var api: XtreamAPI?
    @Published var account: AccountInfo?
    @Published private(set) var accounts: [Account] = []
    @Published private(set) var activeId: String?
    /// Showing the login screen to add another playlist while one is active.
    @Published var addingAccount = false

    init() {
        accounts = Keychain.loadAccounts()
        let saved = UserDefaults.standard.string(forKey: "activeAccount")
        if let acc = accounts.first(where: { $0.id == saved }) ?? accounts.first {
            activate(acc)
        }
    }

    var active: Account? { accounts.first { $0.id == activeId } }

    private func activate(_ acc: Account) {
        guard let api = try? XtreamAPI(credentials: acc.credentials) else { return }
        activeId = acc.id
        UserDefaults.standard.set(acc.id, forKey: "activeAccount")
        account = nil
        self.api = api  // open straight into the app; verify quietly in the background
        Task { self.account = try? await api.login() }
    }

    func signIn(_ creds: Credentials, name: String) async throws {
        let api = try XtreamAPI(credentials: creds)
        let info = try await api.login()
        let title = name.trimmingCharacters(in: .whitespaces).isEmpty
            ? (URL(string: api.credentials.server)?.host ?? "Playlist") : name
        let acc = Account(name: title, credentials: api.credentials)
        accounts.append(acc)
        Keychain.saveAccounts(accounts)
        activeId = acc.id
        UserDefaults.standard.set(acc.id, forKey: "activeAccount")
        account = info
        self.api = api
        addingAccount = false
    }

    func switchTo(_ id: String) {
        guard id != activeId, let acc = accounts.first(where: { $0.id == id }) else { return }
        activate(acc)
    }

    func rename(_ id: String, to name: String) {
        guard let i = accounts.firstIndex(where: { $0.id == id }), !name.isEmpty else { return }
        accounts[i].name = name
        Keychain.saveAccounts(accounts)
    }

    func remove(_ id: String) {
        accounts.removeAll { $0.id == id }
        Keychain.saveAccounts(accounts)
        if id == activeId {
            api = nil; account = nil; activeId = nil
            if let next = accounts.first { activate(next) }
        }
    }

    func signOut() {
        if let id = activeId { remove(id) }
        if accounts.isEmpty { Task { await DiskCache.shared.clear() } }
    }
}
