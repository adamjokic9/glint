import SwiftUI

@main
struct AdamTVApp: App {
    @StateObject private var session = Session()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(session)
                .frame(minWidth: 960, minHeight: 600)
                .preferredColorScheme(.dark)
        }
        .windowStyle(.hiddenTitleBar)
        .commands {
            CommandGroup(after: .appSettings) {
                Button("Sign Out") { session.signOut() }
                    .disabled(session.api == nil)
            }
        }
    }
}

struct RootView: View {
    @EnvironmentObject var session: Session

    var body: some View {
        Group {
            if let api = session.api {
                MainView(api: api)
                    .id(api.credentials.username + api.credentials.server)
            } else {
                LoginView()
            }
        }
        .background(GlowBackground())
    }
}
