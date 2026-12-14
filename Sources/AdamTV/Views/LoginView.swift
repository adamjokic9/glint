import SwiftUI

struct LoginView: View {
    @EnvironmentObject var session: Session
    @State private var name = ""
    @State private var server = ""
    @State private var username = ""
    @State private var password = ""
    @State private var busy = false
    @State private var error: String?

    var body: some View {
        VStack(spacing: 28) {
            VStack(spacing: 8) {
                Image(nsImage: NSApp.applicationIconImage)
                    .resizable().frame(width: 96, height: 96)
                Text("AdamTV").font(.system(size: 34, weight: .semibold, design: .rounded))
                Text("Sign in with your Xtream Codes details").foregroundStyle(Theme.textDim)
            }

            VStack(spacing: 12) {
                field("Playlist name (optional)", text: $name)
                field("Server URL  (http://host:port)", text: $server)
                field("Username", text: $username)
                SecureField("Password", text: $password)
                    .textFieldStyle(.plain).padding(12)
                    .background(Theme.surfaceHigh, in: RoundedRectangle(cornerRadius: 10))
                    .onSubmit(submit)
            }
            .frame(width: 380)

            if let error {
                Text(error).foregroundStyle(.red.opacity(0.9)).font(.callout)
                    .multilineTextAlignment(.center).frame(width: 380)
            }

            Button(action: submit) {
                HStack { if busy { ProgressView().controlSize(.small) }; Text(busy ? "Signing in…" : "Sign In") }
                    .frame(width: 380, height: 40)
                    .background(Theme.gradient, in: RoundedRectangle(cornerRadius: 12))
                    .foregroundStyle(.white)
                    .font(.headline)
            }
            .buttonStyle(.plain)
            .disabled(busy || server.isEmpty || username.isEmpty || password.isEmpty)
            .keyboardShortcut(.defaultAction)

            Text("Your login is stored only in this Mac's Keychain.")
                .font(.caption).foregroundStyle(Theme.textDim)
            if session.addingAccount {
                Button("Cancel") { session.addingAccount = false }.buttonStyle(.plain).foregroundStyle(Theme.accent)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func field(_ placeholder: String, text: Binding<String>) -> some View {
        TextField(placeholder, text: text)
            .textFieldStyle(.plain).padding(12)
            .background(Theme.surfaceHigh, in: RoundedRectangle(cornerRadius: 10))
            .autocorrectionDisabled()
    }

    private func submit() {
        guard !busy else { return }
        busy = true; error = nil
        Task {
            do { try await session.signIn(Credentials(server: server, username: username, password: password), name: name) }
            catch { self.error = error.localizedDescription }
            busy = false
        }
    }
}
