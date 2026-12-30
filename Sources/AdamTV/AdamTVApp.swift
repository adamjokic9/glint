import SwiftUI

@main
struct AdamTVApp: App {
    @StateObject private var session = Session()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(session)
                .environmentObject(AppSettings.shared)
                .frame(minWidth: 960, minHeight: 600)
        }
        .windowStyle(.hiddenTitleBar)
        .defaultSize(AppWindow.comfortableSize)
        .commands {
            CommandGroup(after: .appInfo) {
                Button("Check for Updates…") {
                    Task { await Updater.shared.check(manual: true); Updater.shared.dismissed = false }
                }
            }
            CommandGroup(replacing: .appSettings) {
                Button("Settings…") { NotificationCenter.default.post(name: .openSettings, object: nil) }
                    .keyboardShortcut(",", modifiers: .command)
                    .disabled(session.api == nil)
            }
        }
    }
}

extension Notification.Name {
    static let openSettings = Notification.Name("AdamTV.openSettings")
}

struct RootView: View {
    @EnvironmentObject var session: Session
    @EnvironmentObject var settings: AppSettings

    var body: some View {
        Group {
            if let path = SelfTest.mediaPath {
                SelfTestView(path: path)
            } else if let s = MultiSizeTest.server, let api = try? XtreamAPI(credentials: Credentials(server: s, username: "u", password: "p")) {
                MultiSizeTest(api: api)
            } else if let api = session.api, !session.addingAccount {
                MainView(api: api)
                    .id(api.credentials.username + api.credentials.server)
            } else {
                LoginView()
            }
        }
        .background(GlowBackground().id(settings.palette))
        .foregroundStyle(Theme.text)
        .tint(Theme.accent)
        .preferredColorScheme(settings.palette.isLight ? .light : .dark)
        .overlay(alignment: .top) { UpdateBanner().animation(.snappy, value: Updater.shared.available).animation(.snappy, value: Updater.shared.showStatus) }
        .task {
            AppWindow.fitIfTooSmall()
            // Report a failed install from last time, then check on launch and every 6 hours.
            Updater.shared.verifyLastInstall()
            while !Task.isCancelled {
                if AppSettings.shared.autoUpdateCheck { await Updater.shared.check() }
                try? await Task.sleep(for: .seconds(6 * 3600))
            }
        }
    }
}
