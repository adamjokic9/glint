import Foundation
import SwiftUI

@MainActor
final class Session: ObservableObject {
    @Published var api: XtreamAPI?
    @Published var account: AccountInfo?

    init() {
        if let saved = Keychain.load(), let api = try? XtreamAPI(credentials: saved) {
            self.api = api  // open straight into the app; verify quietly in the background
            Task { self.account = try? await api.login() }
        }
    }

    func signIn(_ creds: Credentials) async throws {
        let api = try XtreamAPI(credentials: creds)
        let info = try await api.login()
        Keychain.save(api.credentials)
        account = info
        self.api = api
    }

    func signOut() {
        Keychain.delete()
        Task { await DiskCache.shared.clear() }
        api = nil
        account = nil
    }
}
