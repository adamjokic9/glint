import Foundation
import AppKit
import SwiftUI

/// Checks the public release feed for a newer AdamTV, downloads it, swaps the app in place and relaunches.
@MainActor
final class Updater: ObservableObject {
    static let shared = Updater()

    /// Same feed the Fire Stick app reads; each release carries AdamTV-mac.zip and AdamTV-firestick.apk.
    static var feed: URL {
        let repo = Bundle.main.object(forInfoDictionaryKey: "AdamTVUpdateRepo") as? String ?? "adamjokic9/glint"
        return URL(string: "https://api.github.com/repos/\(repo)/releases/latest")!
    }
    static let macAsset = "AdamTV-mac.zip"

    struct Release: Equatable {
        let version: String
        let notes: String
        let download: URL
        let page: URL
    }

    enum State: Equatable {
        case idle, checking, upToDate, downloading(Double), installing
        case failed(String)
    }

    @Published private(set) var available: Release?
    @Published private(set) var state: State = .idle
    @Published var dismissed = false

    static var currentVersion: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0"
    }

    func check(manual: Bool = false) async {
        if manual { state = .checking; showStatus = true; lastFailure = nil }
        var req = URLRequest(url: Self.feed)
        req.setValue("AdamTV-Updater", forHTTPHeaderField: "User-Agent")
        req.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        req.timeoutInterval = 15
        req.cachePolicy = .reloadIgnoringLocalCacheData
        do {
            let (data, resp) = try await URLSession.shared.data(for: req)
            guard (resp as? HTTPURLResponse)?.statusCode == 200 else {
                if manual { state = .failed("Couldn't reach the update server.") }
                return
            }
            struct Asset: Decodable { let name: String; let browser_download_url: URL }
            struct GHRelease: Decodable { let tag_name: String; let body: String?; let html_url: URL; let assets: [Asset] }
            let r = try JSONDecoder().decode(GHRelease.self, from: data)
            let version = r.tag_name.trimmingCharacters(in: CharacterSet(charactersIn: "vV"))
            guard let asset = r.assets.first(where: { $0.name == Self.macAsset }),
                  Self.isNewer(version, than: Self.currentVersion) else {
                available = nil
                if manual { state = .upToDate }
                return
            }
            let rel = Release(version: version, notes: r.body ?? "", download: asset.browser_download_url, page: r.html_url)
            if rel != available { dismissed = false }
            available = rel
            state = .idle
        } catch {
            if manual { state = .failed("Couldn't check for updates.") }
        }
    }

    static func isNewer(_ a: String, than b: String) -> Bool {
        let pa = a.split(separator: ".").map { Int($0) ?? 0 }
        let pb = b.split(separator: ".").map { Int($0) ?? 0 }
        for i in 0..<max(pa.count, pb.count) {
            let x = i < pa.count ? pa[i] : 0, y = i < pb.count ? pb[i] : 0
            if x != y { return x > y }
        }
        return false
    }

    // MARK: Install

    /// Set when a manual check finishes, so the banner can say "up to date" or show the problem.
    @Published var showStatus = false
    /// Shown after a restart when the previous update didn't take.
    @Published private(set) var lastFailure: String?

    private static let pendingKey = "pendingUpdateVersion"
    static let logURL = FileManager.default.homeDirectoryForCurrentUser
        .appendingPathComponent("Library/Logs/AdamTV-update.log")

    /// Call once at launch: reports whether the last "Update & Restart" actually installed.
    func verifyLastInstall() {
        let d = UserDefaults.standard
        guard let wanted = d.string(forKey: Self.pendingKey) else { return }
        d.removeObject(forKey: Self.pendingKey)
        if Self.isNewer(wanted, than: Self.currentVersion) {
            let tail = (try? String(contentsOf: Self.logURL, encoding: .utf8))?
                .split(separator: "\n").suffix(3).joined(separator: " · ") ?? ""
            lastFailure = "The update to \(wanted) didn't install. \(tail)"
            showStatus = true
        }
    }

    func install() {
        guard let rel = available else { return }
        state = .downloading(0)
        Task {
            do {
                let zip = try await download(rel.download)
                state = .installing
                // Unzipping ~75 MB takes a few seconds: do it off the main thread so the window stays responsive.
                let newApp = try await Task.detached { try Self.unzip(zip) }.value
                try relaunch(replacingWith: newApp, version: rel.version)
            } catch {
                state = .failed("Update failed: \(error.localizedDescription)")
            }
        }
    }

    private func download(_ url: URL) async throws -> URL {
        // A download task (not byte-by-byte) so a 30 MB file takes seconds, with real progress.
        let (tmp, resp) = try await URLSession.shared.download(from: url, delegate: ProgressDelegate { [weak self] p in
            Task { @MainActor in self?.state = .downloading(p) }
        })
        guard (resp as? HTTPURLResponse)?.statusCode == 200 else { throw UpdateError.download }
        let dest = FileManager.default.temporaryDirectory.appendingPathComponent("AdamTV-update-\(UUID().uuidString).zip")
        try FileManager.default.moveItem(at: tmp, to: dest)
        return dest
    }

    private final class ProgressDelegate: NSObject, URLSessionDownloadDelegate, @unchecked Sendable {
        let onProgress: (Double) -> Void
        init(_ onProgress: @escaping (Double) -> Void) { self.onProgress = onProgress }
        func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didWriteData bytesWritten: Int64,
                        totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64) {
            if totalBytesExpectedToWrite > 0 { onProgress(Double(totalBytesWritten) / Double(totalBytesExpectedToWrite)) }
        }
        func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {}
    }

    nonisolated private static func unzip(_ zip: URL) throws -> URL {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("AdamTV-update-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let p = Process()
        p.executableURL = URL(fileURLWithPath: "/usr/bin/ditto")
        p.arguments = ["-x", "-k", zip.path, dir.path]
        try p.run(); p.waitUntilExit()
        guard p.terminationStatus == 0 else { throw UpdateError.unzip }
        let app = dir.appendingPathComponent("AdamTV.app")
        guard FileManager.default.fileExists(atPath: app.path) else { throw UpdateError.unzip }
        return app
    }

    /// Where the new version goes. Usually where AdamTV already is; but when macOS runs it from a
    /// temporary read-only copy (opened straight from Downloads after "Open Anyway") or the folder
    /// can't be written, it goes to /Applications (or ~/Applications) so it sticks.
    static func installTarget() -> URL {
        let fm = FileManager.default
        let current = Bundle.main.bundleURL
        let translocated = current.path.contains("/AppTranslocation/")
        // Desktop, Documents and Downloads are protected folders: writing there made macOS ask for
        // folder access after every update. Updates go to Applications instead (checked by path
        // first, so even looking doesn't touch the protected folder).
        let home = fm.homeDirectoryForCurrentUser.path
        let protected = ["Desktop", "Documents", "Downloads"].contains { current.path.hasPrefix(home + "/" + $0 + "/") }
        if !translocated, !protected, fm.isWritableFile(atPath: current.deletingLastPathComponent().path) { return current }
        if fm.isWritableFile(atPath: "/Applications") { return URL(fileURLWithPath: "/Applications/AdamTV.app") }
        let apps = fm.homeDirectoryForCurrentUser.appendingPathComponent("Applications")
        try? fm.createDirectory(at: apps, withIntermediateDirectories: true)
        return apps.appendingPathComponent("AdamTV.app")
    }

    private func relaunch(replacingWith newApp: URL, version: String) throws {
        let target = Self.installTarget()
        let fallback = FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent("Applications/AdamTV.app")
        let pid = ProcessInfo.processInfo.processIdentifier
        func q(_ s: String) -> String { "'" + s.replacingOccurrences(of: "'", with: "'\\''") + "'" }
        // Runs after AdamTV quits: swap the app, clear the download quarantine, reopen.
        // Every step is logged so a failure can be shown on the next launch.
        let script = """
        exec >>\(q(Self.logURL.path)) 2>&1
        echo "$(date) updating to \(version) at \(target.path)"
        while kill -0 \(pid) 2>/dev/null; do sleep 0.2; done
        install_to() {
          rm -rf "$1" 2>/dev/null
          /usr/bin/ditto \(q(newApp.path)) "$1" && /usr/bin/xattr -cr "$1" && /usr/bin/open "$1"
        }
        if install_to \(q(target.path)); then echo "installed"; exit 0; fi
        echo "could not write \(target.path), trying ~/Applications"
        mkdir -p \(q(fallback.deletingLastPathComponent().path))
        if install_to \(q(fallback.path)); then echo "installed to ~/Applications"; exit 0; fi
        echo "install failed; opening the new version from the download"
        /usr/bin/xattr -cr \(q(newApp.path)); /usr/bin/open \(q(newApp.path))
        """
        let scriptURL = FileManager.default.temporaryDirectory.appendingPathComponent("adamtv-update-\(UUID().uuidString).sh")
        try script.write(to: scriptURL, atomically: true, encoding: .utf8)
        let p = Process()
        p.executableURL = URL(fileURLWithPath: "/bin/bash")
        p.arguments = ["-c", "nohup /bin/bash \(q(scriptURL.path)) >/dev/null 2>&1 &"]
        try p.run()
        p.waitUntilExit()
        UserDefaults.standard.set(version, forKey: Self.pendingKey)
        UserDefaults.standard.synchronize()
        NSApp.terminate(nil)
    }

    enum UpdateError: LocalizedError {
        case unzip, download
        var errorDescription: String? {
            switch self {
            case .unzip: return "the download couldn't be opened"
            case .download: return "the download didn't finish"
            }
        }
    }
}

/// Slim banner across the top of the window when an update is ready.

struct UpdateBanner: View {
    @ObservedObject var updater = Updater.shared

    var body: some View {
        Group {
            if let rel = updater.available, !updater.dismissed {
                bar {
                    Image(systemName: "arrow.down.circle.fill").font(.title3).foregroundStyle(Theme.gradient)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("ATV \(rel.version) is available").font(.system(size: 13, weight: .bold))
                        Text("You have \(Updater.currentVersion).").font(.caption).foregroundStyle(Theme.textDim)
                    }
                    Spacer()
                    switch updater.state {
                    case .downloading(let p):
                        ProgressView(value: p).frame(width: 140)
                        Text("Downloading…").font(.caption)
                    case .installing:
                        ProgressView().controlSize(.small)
                        Text("Installing…").font(.caption)
                    case .failed(let msg):
                        Text(msg).font(.caption).foregroundStyle(.orange).lineLimit(2)
                        Button("Download page") { NSWorkspace.shared.open(rel.page) }.buttonStyle(.plain).foregroundStyle(Theme.accent)
                        Button("Try again") { updater.install() }.buttonStyle(.plain).foregroundStyle(Theme.accent)
                    default:
                        Button("Later") { updater.dismissed = true }.buttonStyle(.plain).foregroundStyle(Theme.textDim)
                        Button { updater.install() } label: {
                            Text("Update & Restart").font(.system(size: 12, weight: .bold))
                                .padding(.horizontal, 12).frame(height: 30)
                                .background(Theme.gradient, in: RoundedRectangle(cornerRadius: 9))
                        }
                        .buttonStyle(.plain)
                    }
                }
            } else if updater.showStatus, let status {
                bar {
                    Image(systemName: status.icon).font(.title3).foregroundStyle(status.warn ? AnyShapeStyle(Color.orange) : AnyShapeStyle(Theme.gradient))
                    Text(status.text).font(.system(size: 13, weight: .semibold)).lineLimit(2)
                    Spacer()
                    if status.warn {
                        Button("Download page") {
                            NSWorkspace.shared.open(URL(string: "https://github.com/adamjokic9/glint/releases/latest")!)
                        }
                        .buttonStyle(.plain).foregroundStyle(Theme.accent)
                    }
                    Button("OK") { updater.showStatus = false }.buttonStyle(.plain).foregroundStyle(Theme.textDim)
                }
                .task(id: status.text) {
                    guard !status.warn, updater.state != .checking else { return }
                    try? await Task.sleep(for: .seconds(4))
                    updater.showStatus = false
                }
            }
        }
    }

    private var status: (icon: String, text: String, warn: Bool)? {
        if let f = updater.lastFailure { return ("exclamationmark.triangle.fill", f, true) }
        switch updater.state {
        case .checking: return ("arrow.triangle.2.circlepath", "Checking for updates…", false)
        case .upToDate: return ("checkmark.circle.fill", "ATV \(Updater.currentVersion) is up to date.", false)
        case .failed(let m): return ("exclamationmark.triangle.fill", m, true)
        default: return nil
        }
    }

    private func bar<C: View>(@ViewBuilder _ content: () -> C) -> some View {
        HStack(spacing: 14) { content() }
            .padding(.horizontal, 16).padding(.vertical, 10)
            .card(radius: 16, highlighted: true)
            .background(Theme.background.opacity(0.85), in: RoundedRectangle(cornerRadius: 16))
            .frame(maxWidth: 640)
            .padding(.top, 12)
            .transition(.move(edge: .top).combined(with: .opacity))
    }
}
