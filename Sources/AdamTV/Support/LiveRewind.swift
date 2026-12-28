import Foundation

/// What a live channel can be rewound to, in seconds of the player's clock.
struct RewindState: Equatable {
    var start = 0.0
    var at = 0.0
    var live = 0.0
    var behind: Double { max(0, live - at) }
}

/// Keeps the last part of the live channel in mpv's cache file, so it can be paused and rewound over the
/// one connection that's already open. mpv only ever adds to that file, so everything older than the
/// chosen time is given back to the disk here.
@MainActor
final class LiveRewind {
    /// The part of mpv's "demuxer-cache-state" used here.
    struct Cache: Decodable {
        struct Range: Decodable { let start: Double, end: Double }
        let ranges: [Range]
        let fileBytes: Int64
        enum CodingKeys: String, CodingKey { case ranges = "seekable-ranges", fileBytes = "file-cache-bytes" }
        init(from d: Decoder) throws {
            let c = try d.container(keyedBy: CodingKeys.self)
            ranges = try c.decodeIfPresent([Range].self, forKey: .ranges) ?? []
            fileBytes = try c.decodeIfPresent(Int64.self, forKey: .fileBytes) ?? 0
        }
    }

    private static let root = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        .appendingPathComponent("app.glint.iptv/rewind", isDirectory: true)
    /// Files left from the last run go once, before the first channel.
    private static let cleaned: Void = { try? FileManager.default.removeItem(at: root) }()

    let dir: URL
    let keep: Double   // seconds
    /// How long the file was when each moment was the newest.
    private var written: [(time: Double, bytes: Int64)] = []
    private var freed: Int64 = 0

    /// Nil when there's too little space to keep anything.
    init?(minutes: Int) {
        _ = Self.cleaned
        dir = Self.root.appendingPathComponent(UUID().uuidString, isDirectory: true)
        keep = Double(minutes) * 60
        let free = (try? Self.root.deletingLastPathComponent().deletingLastPathComponent()
            .resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey]))?.volumeAvailableCapacityForImportantUsage ?? 0
        guard free > 5_000_000_000 + Int64(minutes) * 100_000_000,
              (try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)) != nil else { return nil }
    }

    deinit { try? FileManager.default.removeItem(at: dir) }

    /// Memory for mpv's list of what's in the file: about 32 KB for each second of a 50 fps channel.
    var listBytes: Int { Int(keep) * 45_000 }

    /// Where the kept part begins and ends. Never drops what's being watched.
    func range(_ cache: Cache, position: Double) -> (start: Double, end: Double)? {
        guard let r = cache.ranges.max(by: { $0.end < $1.end }), r.end > r.start else { return nil }
        return (max(r.start, min(r.end - keep, position)), r.end)
    }

    /// Gives back the disk space of everything more than a minute older than the kept part.
    func trim(_ cache: Cache, start: Double, end: Double) {
        if end - (written.last?.time ?? -.infinity) >= 10 { written.append((end, cache.fileBytes)) }
        guard let i = written.lastIndex(where: { $0.time <= start - 60 }) else { return }
        let to = written[i].bytes / 4096 * 4096
        written.removeFirst(i)
        guard to - freed > 16_000_000, let file = newestFile() else { return }
        let from = freed
        freed = to
        DispatchQueue.global(qos: .utility).async {
            let fd = Darwin.open(file.path, O_RDWR)
            guard fd >= 0 else { return }
            var hole = fpunchhole_t(fp_flags: 0, reserved: 0, fp_offset: from, fp_length: to - from)
            _ = fcntl(fd, F_PUNCHHOLE, &hole)
            Darwin.close(fd)
        }
    }

    private func newestFile() -> URL? {
        let files = (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? []
        return files.count == 1 ? files[0] : nil
    }
}
