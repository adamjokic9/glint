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
        if manual { state = .checking }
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

    func install() {
        guard let rel = available else { return }
        state = .downloading(0)
        Task {
            do {
                let zip = try await download(rel.download)
                state = .installing
                let newApp = try unzip(zip)
                try relaunch(replacingWith: newApp)
            } catch {
                state = .failed("Update failed: \(error.localizedDescription)")
                NSWorkspace.shared.open(rel.page)
            }
        }
    }

    private func download(_ url: URL) async throws -> URL {
        let (bytes, resp) = try await URLSession.shared.bytes(from: url)
        let total = Double(resp.expectedContentLength)
        let dest = FileManager.default.temporaryDirectory.appendingPathComponent("AdamTV-update-\(UUID().uuidString).zip")
        FileManager.default.createFile(atPath: dest.path, contents: nil)
        let handle = try FileHandle(forWritingTo: dest)
        defer { try? handle.close() }
        var buffer = Data(); buffer.reserveCapacity(1 << 20)
        var received = 0.0
        for try await b in bytes {
            buffer.append(b)
            if buffer.count >= 1 << 20 {
                try handle.write(contentsOf: buffer)
                received += Double(buffer.count); buffer.removeAll(keepingCapacity: true)
                if total > 0 { state = .downloading(received / total) }
            }
        }
        try handle.write(contentsOf: buffer)
        return dest
    }

    private func unzip(_ zip: URL) throws -> URL {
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

    private func relaunch(replacingWith newApp: URL) throws {
        let current = Bundle.main.bundleURL
        let parent = current.deletingLastPathComponent()
        guard FileManager.default.isWritableFile(atPath: parent.path) else { throw UpdateError.notWritable }
        let pid = ProcessInfo.processInfo.processIdentifier
        let script = """
        while kill -0 \(pid) 2>/dev/null; do sleep 0.2; done
        rm -rf "\(current.path)"
        /usr/bin/ditto "\(newApp.path)" "\(current.path)"
        /usr/bin/xattr -dr com.apple.quarantine "\(current.path)" 2>/dev/null
        /usr/bin/open "\(current.path)"
        """
        let p = Process()
        p.executableURL = URL(fileURLWithPath: "/bin/bash")
        p.arguments = ["-c", "nohup /bin/bash -c '\(script.replacingOccurrences(of: "'", with: "'\\''"))' >/dev/null 2>&1 &"]
        try p.run()
        NSApp.terminate(nil)
    }

    enum UpdateError: LocalizedError {
        case unzip, notWritable
        var errorDescription: String? {
            switch self {
            case .unzip: return "the download couldn't be opened"
            case .notWritable: return "AdamTV's folder can't be written to, so the release page was opened instead"
            }
        }
    }
}

/// Slim banner across the top of the window when an update is ready.

struct UpdateBanner: View {
    @ObservedObject var updater = Updater.shared

    var body: some View {
        if let rel = updater.available, !updater.dismissed {
            HStack(spacing: 14) {
                Image(systemName: "arrow.down.circle.fill").font(.title3).foregroundStyle(Theme.gradient)
                VStack(alignment: .leading, spacing: 2) {
                    Text("AdamTV \(rel.version) is available").font(.system(size: 13, weight: .bold))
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
            .padding(.horizontal, 16).padding(.vertical, 10)
            .card(radius: 16, highlighted: true)
            .background(Theme.background.opacity(0.85), in: RoundedRectangle(cornerRadius: 16))
            .frame(maxWidth: 640)
            .padding(.top, 12)
            .transition(.move(edge: .top).combined(with: .opacity))
        }
    }
}
