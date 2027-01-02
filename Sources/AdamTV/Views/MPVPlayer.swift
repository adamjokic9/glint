import AppKit
import SwiftUI
import OpenGL
import OpenGL.GL
import OpenGL.GL3
import Libmpv

/// Playback engine built on libmpv (FFmpeg underneath), so it opens every format IPTV
/// providers use: MPEG-TS and HLS live streams, MKV/AVI/MP4 movies and episodes.
@MainActor
final class MPVPlayer: ObservableObject {
    @Published private(set) var position: Double = 0
    @Published private(set) var duration: Double = 0
    /// How far a movie or episode has loaded, as a position in it.
    @Published private(set) var loadedTo: Double = 0
    /// While stalled: how much of what it's waiting for has loaded, 0...100.
    @Published private(set) var stallPercent = 0
    @Published private(set) var paused = false
    @Published private(set) var buffering = false
    /// Played to the end of what the server sent.
    @Published private(set) var ended = false
    @Published fileprivate(set) var playing = false
    @Published var error: String? { didSet { if error != nil { reconnect() } } }
    @Published var volume: Double = 100 { didSet { setDouble("volume", volume) } }
    @Published private(set) var stats = StreamStats()
    /// Live TV is paused or rewound: showing something older than live.
    @Published private(set) var behindLive = false
    /// How far live TV can go back and where it is now. Nil when it can't be rewound.
    @Published private(set) var rewind: RewindState?

    nonisolated(unsafe) let handle: OpaquePointer
    private let events: MPVEvents
    weak var renderView: MPVGLView?

    /// The one video view for this player. It's moved between screens (preview, full screen)
    /// instead of being rebuilt: tearing down mpv's render context mid-stream turns video off,
    /// which is what left full screen black.
    @MainActor lazy var videoView: MPVGLView = {
        let v = MPVGLView(frame: .zero)
        v.attach(to: self)
        return v
    }()

    init() {
        handle = mpv_create()
        events = MPVEvents(handle: handle)
        opt("vo", "libmpv")
        opt("hwdec", "auto-safe")
        opt("ytdl", "no")
        opt("terminal", "no")
        opt("input-default-bindings", "no")
        opt("input-vo-keyboard", "no")
        opt("osc", "no")
        opt("keep-open", "yes")
        opt("cache", "yes")
        opt("demuxer-max-bytes", "64MiB")
        opt("demuxer-max-back-bytes", "16MiB")
        opt("network-timeout", "15")
        opt("user-agent", "AdamTV/1.0")
        opt("audio-client-name", "AdamTV")
        opt("subs-fallback", "yes")
        mpv_initialize(handle)
        volume = AppSettings.shared.defaultVolume
        var v = volume
        mpv_set_property(handle, "volume", MPV_FORMAT_DOUBLE, &v)

        mpv_observe_property(handle, 1, "time-pos", MPV_FORMAT_DOUBLE)
        mpv_observe_property(handle, 2, "duration", MPV_FORMAT_DOUBLE)
        mpv_observe_property(handle, 3, "pause", MPV_FORMAT_FLAG)
        mpv_observe_property(handle, 4, "paused-for-cache", MPV_FORMAT_FLAG)
        mpv_observe_property(handle, 5, "core-idle", MPV_FORMAT_FLAG)
        mpv_observe_property(handle, 6, "video-params/w", MPV_FORMAT_DOUBLE)
        mpv_observe_property(handle, 7, "video-params/h", MPV_FORMAT_DOUBLE)
        mpv_observe_property(handle, 13, "eof-reached", MPV_FORMAT_FLAG)
        mpv_observe_property(handle, 8, "container-fps", MPV_FORMAT_DOUBLE)
        mpv_observe_property(handle, 9, "estimated-vf-fps", MPV_FORMAT_DOUBLE)
        mpv_observe_property(handle, 10, "video-codec-name", MPV_FORMAT_STRING)
        mpv_observe_property(handle, 11, "video-bitrate", MPV_FORMAT_DOUBLE)
        mpv_observe_property(handle, 12, "audio-codec-name", MPV_FORMAT_STRING)
        mpv_observe_property(handle, 14, "demuxer-cache-time", MPV_FORMAT_DOUBLE)
        mpv_observe_property(handle, 15, "cache-buffering-state", MPV_FORMAT_DOUBLE)

        mpv_set_wakeup_callback(handle, { ctx in
            guard let ctx else { return }
            Unmanaged<MPVEvents>.fromOpaque(ctx).takeUnretainedValue().wake()
        }, Unmanaged.passUnretained(events).toOpaque())
        events.player = self
    }

    /// mpv must be shut down in this order: no more callbacks, then the render context (on the main
    /// thread; mpv aborts the whole app if it's still there), then mpv itself. The last step waits
    /// for the stream to close, so it runs in the background instead of freezing the window.
    deinit {
        let h = handle, events = events, view = renderView
        mpv_set_wakeup_callback(h, nil, nil)
        let finish = {
            MainActor.assumeIsolated { view?.freeRenderContext() }
            DispatchQueue.global(qos: .utility).async {
                events.drain()
                mpv_terminate_destroy(h)
            }
        }
        if Thread.isMainThread { finish() } else { DispatchQueue.main.async(execute: finish) }
    }

    // MARK: Control

    /// Applies the Player settings; called before every stream so changes take effect right away.
    private func applySettings() {
        let st = AppSettings.shared
        prop("hwdec", st.hardwareDecoding ? "auto-safe" : "no")
        prop("cache-secs", String(st.bufferSeconds))
        prop("demuxer-readahead-secs", String(st.bufferSeconds))
        if movie {
            // Download without a break, up to half a gigabyte ahead. After a stall, save up more
            // before carrying on (and more again each time), so a slow file pauses rarely.
            prop("cache-secs", "3600")
            prop("demuxer-readahead-secs", "3600")
            prop("demuxer-max-bytes", "512MiB")
            prop("demuxer-max-back-bytes", "64MiB")
            prop("cache-pause-wait", "2")
        }
        applyRewind()
        prop("deinterlace", st.deinterlace == "on" ? "yes" : "no")
        switch st.aspect {
        case "16:9", "4:3", "21:9":
            prop("keepaspect", "yes"); prop("panscan", "0"); prop("video-aspect-override", st.aspect)
        case "stretch":
            prop("keepaspect", "no"); prop("panscan", "0"); prop("video-aspect-override", "no")
        case "zoom":
            prop("keepaspect", "yes"); prop("panscan", "1.0"); prop("video-aspect-override", "no")
        default:
            prop("keepaspect", "yes"); prop("panscan", "0"); prop("video-aspect-override", "no")
        }
        prop("alang", st.audioLanguage)
        prop("slang", st.subtitleLanguage)
        prop("sid", st.subtitlesOn ? "auto" : "no")
        prop("user-agent", st.userAgent.isEmpty ? "AdamTV/1.0" : st.userAgent)
    }

    func prop(_ name: String, _ value: String) { mpv_set_property_string(handle, name, value) }

    /// The live channel to pick up again if its stream drops (nil for movies, episodes and tiles).
    private var liveURL: URL?
    /// Playing a movie or episode, which loads much further ahead than live TV.
    private var movie = false
    private var stalls = 0
    private var jumped = Date.distantPast   // when the movie was last opened or seeked
    /// Seconds to save up after the first stall, the second, and every one after that.
    private static let stallWaits = ["8", "15", "30"]
    private var streamed = false          // the current stream has shown something
    private var retries = 0
    private var retry: Task<Void, Never>?

    func load(_ url: URL, start: Double = 0, live: Bool = false, movie: Bool = false, canRewind: Bool = false) {
        retry?.cancel()
        liveURL = live ? url : nil
        self.canRewind = canRewind
        self.movie = movie
        stalls = 0
        retries = 0
        open(url, start: start)
    }

    /// A live stream that was playing and dropped (a provider hiccup, Wi-Fi) is opened again, up to 5
    /// times with a longer wait each time. One that never started shows its error straight away.
    private func reconnect() {
        guard let url = liveURL, streamed || retries > 0, retries < 5 else { return }
        retries += 1
        error = nil
        buffering = true
        let wait = Double(retries) * 1.5
        retry?.cancel()
        retry = Task { [weak self] in
            try? await Task.sleep(for: .seconds(wait))
            if !Task.isCancelled { self?.open(url) }
        }
    }

    private func open(_ url: URL, start: Double = 0) {
        applySettings()
        error = nil
        streamed = false
        position = 0; duration = 0; loadedTo = 0
        ended = false
        jumped = Date()
        stats = StreamStats()
        DisplayRefresh.shared.report(self, fps: 0)
        var args = [url.absoluteString, "replace", "-1"]
        if start > 0 { args.append("start=\(Int(start))") }
        command("loadfile", args)
        setFlag("pause", false)
    }

    /// Loads anything mpv understands (used by the CI video test with a generated pattern).
    func loadRaw(_ target: String) {
        applySettings()
        error = nil
        command("loadfile", [target, "replace"])
        setFlag("pause", false)
    }

    func stop() {
        retry?.cancel(); liveURL = nil; endRewind(); command("stop", []); playing = false; DisplayRefresh.shared.report(self, fps: 0)
    }

    // MARK: Pause and rewind live TV

    /// The main live player, whose channel can be rewound. Multiview screens can't.
    private var canRewind = false
    private var tape: LiveRewind?
    private var tapeWatch: Task<Void, Never>?
    /// Why the channel can't be rewound, for the message when someone tries.
    private var noRewind = "Nothing to rewind yet"
    /// How far playback normally runs behind the newest picture received: that much still counts as live.
    private var liveLag = 0.0
    /// Where skipping will land. Presses in quick succession add up.
    private var skipTo: Double?
    private var skip: Task<Void, Never>?

    private func endRewind() {
        tapeWatch?.cancel(); skip?.cancel()
        tape = nil; skipTo = nil; liveLag = 0
        noRewind = "Nothing to rewind yet"
        if behindLive { behindLive = false }
        if rewind != nil { rewind = nil }
    }

    /// Called for every stream that opens: sets up the recording, or makes sure there is none.
    private func applyRewind() {
        guard !movie else { return }
        endRewind()
        let minutes = AppSettings.shared.rewindMinutes
        if canRewind, let url = liveURL {
            if minutes <= 0 { noRewind = "Live rewind is off. Turn it on in Settings, Player" }
            else if url.pathExtension == "m3u8" { noRewind = "Rewind needs the MPEG-TS stream format (Settings, Live TV)" }
            else {
                tape = LiveRewind(minutes: minutes)
                if tape == nil { noRewind = "Can't rewind: this Mac is low on free storage" }
            }
        }
        guard let tape else {
            prop("cache-on-disk", "no")
            prop("demuxer-lavf-linearize-timestamps", "auto")
            prop("demuxer-max-bytes", "64MiB")
            prop("demuxer-max-back-bytes", "16MiB")
            return
        }
        prop("demuxer-cache-dir", tape.dir.path)
        prop("demuxer-cache-unlink-files", "whendone")
        prop("cache-on-disk", "yes")
        // Keep receiving however far behind live the picture is, or the server would drop the connection.
        prop("cache-secs", "36000")
        prop("demuxer-readahead-secs", "36000")
        prop("demuxer-max-bytes", String(tape.listBytes))
        prop("demuxer-max-back-bytes", String(tape.listBytes))
        // Some feeds' clocks start over every few minutes; without this everything before that is lost.
        prop("demuxer-lavf-linearize-timestamps", "yes")
        tapeWatch = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(500))
                guard let self, let tape = self.tape, !Task.isCancelled else { return }
                self.events.readCache { [weak self] cache in
                    guard let self, self.tape === tape else { return }
                    self.update(tape, cache)
                }
            }
        }
    }

    private func update(_ tape: LiveRewind, _ cache: LiveRewind.Cache) {
        guard streamed, let r = tape.range(cache, position: position) else { return }
        tape.trim(cache, start: r.start, end: r.end)
        // Not right after going back to live, while the position is still the old one.
        if !behindLive, Date().timeIntervalSince(jumped) > 2 { liveLag = min(max(r.end - position, 0), 120) }
        let live = max(r.start, r.end - liveLag)
        rewind = RewindState(start: r.start, at: behindLive ? min(skipTo ?? position, live) : live, live: live)
    }

    /// Pauses live TV, or carries on from there. Returns a message when it can't.
    func pauseLive() -> String? {
        if paused { setFlag("pause", false); return nil }
        guard rewind != nil else { return noRewind }
        behindLive = true
        setFlag("pause", true)
        return nil
    }

    /// Skips back (negative) or forward. Reaching the newest picture goes back to live.
    func skipLive(_ seconds: Double) -> String? {
        if seconds > 0 && !behindLive { return nil }
        guard let r = rewind else { return noRewind }
        let to = (skipTo ?? (behindLive ? position : r.live)) + seconds
        if seconds > 0 && to >= r.live - 1 { goLive(); return nil }
        behindLive = true
        goTo(to)
        return to < r.start ? "That's as far back as it goes" : nil
    }

    /// Goes to a moment on the rewind bar.
    func seekLive(to: Double) {
        guard let r = rewind else { return }
        if to >= r.live - 2 { goLive() } else { behindLive = true; goTo(to) }
    }

    private func goTo(_ to: Double) {
        guard let r = rewind else { return }
        let target = max(to, r.start + 0.5)
        skipTo = target
        rewind?.at = target
        skip?.cancel()
        skip = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(250))
            guard let self, !Task.isCancelled else { return }
            self.command("seek", [String(target), "absolute+exact"])
            // The position catches up a moment later; until then the bar stays where it will be.
            try? await Task.sleep(for: .milliseconds(600))
            if !Task.isCancelled { self.skipTo = nil }
        }
    }

    /// Back to the newest picture.
    func goLive() {
        guard behindLive, let r = rewind else { return }
        skip?.cancel(); skipTo = nil
        jumped = Date()
        command("seek", [String(max(r.start, r.live - max(0, 2 - liveLag))), "absolute"])
        behindLive = false
        setFlag("pause", false)
    }

    /// Next audio track; returns a short label for a toast, e.g. "Audio: English (2/3)".
    func cycleAudio() -> String { cycle("aid", kind: "audio", label: "Audio") }
    /// Next subtitle track (or off); returns a short label for a toast.
    func cycleSubtitles() -> String { cycle("sid", kind: "sub", label: "Subtitles") }

    private func cycle(_ prop: String, kind: String, label: String) -> String {
        command("cycle", [prop])
        let count = Int(string("track-list/count") ?? "") ?? 0
        var total = 0, index = 0
        for i in 0..<count where string("track-list/\(i)/type") == kind {
            total += 1
            if string("track-list/\(i)/selected") == "yes" { index = total }
        }
        if total == 0 { return "\(label): none in this stream" }
        guard index > 0 else { return "\(label): off" }
        let name = string("current-tracks/\(kind)/lang") ?? string("current-tracks/\(kind)/title") ?? "Track"
        return "\(label): \(name.isEmpty ? "Track" : name) (\(index)/\(total))"
    }

    func string(_ name: String) -> String? {
        guard let c = mpv_get_property_string(handle, name) else { return nil }
        defer { mpv_free(c) }
        return String(cString: c)
    }
    func togglePause() { setFlag("pause", !paused) }
    func seek(to seconds: Double) { jumped = Date(); command("seek", [String(seconds), "absolute"]) }
    func seek(by seconds: Double) { jumped = Date(); command("seek", [String(seconds), "relative"]) }

    // MARK: mpv plumbing

    private func opt(_ name: String, _ value: String) { mpv_set_option_string(handle, name, value) }

    private func setFlag(_ name: String, _ on: Bool) {
        var v: Int32 = on ? 1 : 0
        mpv_set_property(handle, name, MPV_FORMAT_FLAG, &v)
    }

    private func setDouble(_ name: String, _ value: Double) {
        var v = value
        mpv_set_property(handle, name, MPV_FORMAT_DOUBLE, &v)
    }

    private func command(_ name: String, _ args: [String]) {
        var cargs: [UnsafeMutablePointer<CChar>?] = ([name] + args).map { strdup($0) }
        cargs.append(nil)
        defer { cargs.forEach { free($0) } }
        cargs.withUnsafeMutableBufferPointer { buf in
            buf.baseAddress!.withMemoryRebound(to: UnsafePointer<CChar>?.self, capacity: buf.count) { ptr in
                _ = mpv_command_async(handle, 0, ptr)
            }
        }
    }

    fileprivate func apply(_ name: String, _ dbl: Double?, _ flag: Bool?, _ str: String?) {
        switch name {
        case "video-params/w": stats.width = Int(dbl ?? 0)
        case "video-params/h": stats.height = Int(dbl ?? 0)
        case "container-fps": stats.containerFPS = dbl ?? 0; DisplayRefresh.shared.report(self, fps: stats.fps)
        case "estimated-vf-fps":
            // mpv revises these many times a second. Publish only what a badge would show differently.
            let fps = dbl ?? 0
            DisplayRefresh.shared.report(self, fps: fps > 1 ? fps : stats.containerFPS)
            if fps.rounded() != stats.measuredFPS.rounded() { stats.measuredFPS = fps }
        case "video-codec-name": stats.videoCodec = str ?? ""
        case "audio-codec-name": stats.audioCodec = str ?? ""
        case "video-bitrate":
            let rate = dbl ?? 0
            if abs(rate - stats.bitrate) > stats.bitrate * 0.1 { stats.bitrate = rate }
        case "time-pos":
            // Sent for every frame; four times a second is plenty for a progress bar.
            let t = dbl ?? 0
            if t > 0 { streamed = true }
            if t > 15 { retries = 0 }   // running well again
            if t == 0 || abs(t - position) >= 0.25 { position = t }
        case "duration":
            let d = dbl ?? 0
            if d == 0 || abs(d - duration) >= 1 { duration = d }
        case "eof-reached":
            if ended != (flag ?? false) { ended = flag ?? false }
            if flag == true { reconnect() }
        case "pause": paused = flag ?? false
        case "demuxer-cache-time":
            // Only movies show this; live screens needn't redraw for it.
            guard movie else { break }
            let t = dbl ?? 0
            if t == 0 || abs(t - loadedTo) >= 1 { loadedTo = t }
        case "cache-buffering-state": if movie { stallPercent = Int(dbl ?? 0) }
        case "paused-for-cache":
            if movie, flag == true {
                if Date().timeIntervalSince(jumped) < 4 {
                    prop("cache-pause-wait", "2")   // just opened or seeked: get going quickly
                } else {
                    prop("cache-pause-wait", Self.stallWaits[min(stalls, Self.stallWaits.count - 1)])
                    stalls += 1
                }
            }
            buffering = flag ?? false
        case "core-idle": if flag == true && playing && !paused { buffering = true } else if flag == false { buffering = false }
        default: break
        }
    }
}

/// Reads mpv's events. mpv's own threads call this, never the player: a call that arrived while a
/// Multiview screen was closing used to hold the player for a moment, so the player could end up
/// being torn down on mpv's thread, which hangs or aborts the app.
private final class MPVEvents: @unchecked Sendable {
    private let handle: OpaquePointer
    private let queue = DispatchQueue(label: "glint.mpv.events")
    /// Set once, before any event is read; read only on the main actor.
    nonisolated(unsafe) weak var player: MPVPlayer?

    init(handle: OpaquePointer) { self.handle = handle }

    /// Waits for events already being read.
    func drain() { queue.sync {} }

    func wake() { queue.async { self.read() } }

    /// What mpv has kept of the stream. Asked here because the answer can take a moment.
    func readCache(_ done: @escaping @MainActor (LiveRewind.Cache) -> Void) {
        queue.async {
            guard let c = mpv_get_property_string(self.handle, "demuxer-cache-state") else { return }
            defer { mpv_free(c) }
            guard let cache = try? JSONDecoder().decode(LiveRewind.Cache.self, from: Data(String(cString: c).utf8)) else { return }
            Task { @MainActor in done(cache) }
        }
    }

    private func read() {
        while true {
            guard let ev = mpv_wait_event(handle, 0)?.pointee, ev.event_id != MPV_EVENT_NONE else { break }
            switch ev.event_id {
            case MPV_EVENT_PROPERTY_CHANGE:
                guard let p = UnsafePointer<mpv_event_property>(OpaquePointer(ev.data))?.pointee else { continue }
                let name = String(cString: p.name)
                var dbl: Double?
                var flag: Bool?
                var str: String?
                if p.format == MPV_FORMAT_DOUBLE, let d = p.data { dbl = d.assumingMemoryBound(to: Double.self).pointee }
                if p.format == MPV_FORMAT_FLAG, let d = p.data { flag = d.assumingMemoryBound(to: Int32.self).pointee != 0 }
                if p.format == MPV_FORMAT_STRING, let d = p.data,
                   let c = d.assumingMemoryBound(to: UnsafePointer<CChar>?.self).pointee { str = String(cString: c) }
                Task { @MainActor [dbl, flag, str] in self.player?.apply(name, dbl, flag, str) }
            case MPV_EVENT_FILE_LOADED:
                Task { @MainActor in self.player?.playing = true; self.player?.error = nil }
            case MPV_EVENT_END_FILE:
                if let e = UnsafePointer<mpv_event_end_file>(OpaquePointer(ev.data))?.pointee,
                   e.reason == MPV_END_FILE_REASON_ERROR {
                    let msg = String(cString: mpv_error_string(e.error))
                    Task { @MainActor in
                        self.player?.playing = false
                        self.player?.error = "This stream couldn't be played (\(msg))."
                    }
                }
            default:
                break
            }
        }
    }
}

/// What the stream is actually delivering, as reported by the decoder.
struct StreamStats: Codable, Equatable {
    var width = 0
    var height = 0
    var containerFPS = 0.0
    var measuredFPS = 0.0
    var videoCodec = ""
    var audioCodec = ""
    var bitrate = 0.0

    var hasVideo: Bool { height > 0 }

    var fps: Double { measuredFPS > 1 ? measuredFPS : containerFPS }

    var definition: String {
        switch height {
        case 2000...: return "4K"
        case 1400...: return "1440p"
        case 1000...: return "1080p"
        case 700...: return "720p"
        case 1...: return "SD \(height)p"
        default: return ""
        }
    }

    var tier: String {
        switch height {
        case 2000...: return "UHD"
        case 1000...: return "FHD"
        case 700...: return "HD"
        case 1...: return "SD"
        default: return ""
        }
    }

    /// e.g. "1080p · 50 fps"
    var short: String {
        guard hasVideo else { return "" }
        let f = fps
        return f > 1 ? "\(definition) · \(Int(f.rounded())) fps" : definition
    }

    /// e.g. "1920×1080 · 50 fps · H264 · 6.2 Mbps · AAC"
    var detail: String {
        var parts: [String] = []
        if hasVideo { parts.append("\(width)×\(height)") }
        if fps > 1 { parts.append(String(format: "%.0f fps", fps)) }
        if !videoCodec.isEmpty { parts.append(videoCodec.uppercased()) }
        if bitrate > 0 { parts.append(String(format: "%.1f Mbps", bitrate / 1_000_000)) }
        if !audioCodec.isEmpty { parts.append(audioCodec.uppercased()) }
        return parts.joined(separator: " · ")
    }
}

// MARK: - Video surface

/// OpenGL surface that libmpv renders into. Only one is attached to a player at a time.
/// Video surface: a layer-hosting view backed by a CAOpenGLLayer (the approach mpv's own macOS player
/// and IINA use). Unlike NSOpenGLView it keeps drawing correctly when SwiftUI resizes it, when the
/// window goes full screen, and inside layer-backed hierarchies.
final class MPVGLView: NSView {
    weak var player: MPVPlayer?
    let videoLayer = MPVVideoLayer()

    override init(frame: NSRect) {
        super.init(frame: frame)
        layer = videoLayer          // layer-hosting: set the layer before wantsLayer
        wantsLayer = true
        layerContentsRedrawPolicy = .duringViewResize
    }

    required init?(coder: NSCoder) { fatalError() }

    override var isOpaque: Bool { true }
    override var acceptsFirstResponder: Bool { false }
    override var mouseDownCanMoveWindow: Bool { false }

    override func viewDidChangeBackingProperties() {
        super.viewDidChangeBackingProperties()
        videoLayer.contentsScale = window?.backingScaleFactor ?? 2
        videoLayer.setNeedsDisplay()
    }

    override func viewDidMoveToWindow() {
        super.viewDidMoveToWindow()
        videoLayer.contentsScale = window?.backingScaleFactor ?? 2
        videoLayer.setNeedsDisplay()
    }

    override func setFrameSize(_ newSize: NSSize) {
        super.setFrameSize(newSize)
        videoLayer.setNeedsDisplay()
    }

    @MainActor
    func attach(to player: MPVPlayer) {
        if player.renderView === self, videoLayer.renderCtx != nil { return }
        player.renderView?.freeRenderContext()
        self.player = player
        player.renderView = self
        videoLayer.create(for: player)
    }

    @MainActor
    func freeRenderContext() {
        videoLayer.free()
        if player?.renderView === self { player?.renderView = nil }
    }
}

final class MPVVideoLayer: CAOpenGLLayer {
    /// Self-test hook (CI only): reports the drawn size in pixels and the average brightness (0...1).
    nonisolated(unsafe) static var probe: ((Int, Int, Double) -> Void)?
    nonisolated(unsafe) static var probeInfo = ""

    private static func sampleBrightness(_ viewport: [GLint], fbo: GLint) -> Double {
        glBindFramebuffer(GLenum(GL_READ_FRAMEBUFFER), GLuint(fbo))
        var sum = 0.0
        for gx in 1...3 { for gy in 1...3 {
            var px = [UInt8](repeating: 0, count: 4)
            glReadPixels(viewport[2] * GLint(gx) / 4, viewport[3] * GLint(gy) / 4, 1, 1,
                         GLenum(GL_RGBA), GLenum(GL_UNSIGNED_BYTE), &px)
            sum += (Double(px[0]) + Double(px[1]) + Double(px[2])) / (3 * 255)
        } }
        return sum / 9
    }
    fileprivate(set) var renderCtx: OpaquePointer?
    private let pixelFormat: CGLPixelFormatObj
    private let glContext: CGLContextObj

    override init() {
        var pf: CGLPixelFormatObj?
        var count: GLint = 0
        let wanted: [[CGLPixelFormatAttribute]] = [
            [kCGLPFAOpenGLProfile, CGLPixelFormatAttribute(kCGLOGLPVersion_3_2_Core.rawValue),
             kCGLPFADoubleBuffer, kCGLPFAAccelerated, kCGLPFAAllowOfflineRenderers,
             kCGLPFAColorSize, CGLPixelFormatAttribute(32), CGLPixelFormatAttribute(0)],
            [kCGLPFAOpenGLProfile, CGLPixelFormatAttribute(kCGLOGLPVersion_3_2_Core.rawValue),
             kCGLPFADoubleBuffer, kCGLPFAAllowOfflineRenderers, CGLPixelFormatAttribute(0)],
        ]
        for var attrs in wanted where pf == nil { CGLChoosePixelFormat(&attrs, &pf, &count) }
        var ctx: CGLContextObj?
        CGLCreateContext(pf!, nil, &ctx)
        var swap: GLint = 1
        CGLSetParameter(ctx!, kCGLCPSwapInterval, &swap)
        pixelFormat = pf!
        glContext = ctx!
        super.init()
        isAsynchronous = false
        isOpaque = true
        needsDisplayOnBoundsChange = true
        backgroundColor = NSColor.black.cgColor
        autoresizingMask = [.layerWidthSizable, .layerHeightSizable]
    }

    /// Core Animation makes copies for presentation; they share the same GL objects.
    override init(layer: Any) {
        let other = layer as! MPVVideoLayer
        pixelFormat = other.pixelFormat
        glContext = other.glContext
        renderCtx = other.renderCtx
        super.init(layer: layer)
    }

    required init?(coder: NSCoder) { fatalError() }

    override func copyCGLPixelFormat(forDisplayMask mask: UInt32) -> CGLPixelFormatObj { pixelFormat }
    override func copyCGLContext(forPixelFormat pf: CGLPixelFormatObj) -> CGLContextObj { glContext }
    // We own these for the layer's whole life, so Core Animation mustn't release them.
    override func releaseCGLContext(_ ctx: CGLContextObj) {}
    override func releaseCGLPixelFormat(_ pf: CGLPixelFormatObj) {}

    override func canDraw(inCGLContext ctx: CGLContextObj, pixelFormat pf: CGLPixelFormatObj,
                          forLayerTime t: CFTimeInterval, displayTime ts: UnsafePointer<CVTimeStamp>?) -> Bool { true }

    override func draw(inCGLContext ctx: CGLContextObj, pixelFormat pf: CGLPixelFormatObj,
                       forLayerTime t: CFTimeInterval, displayTime ts: UnsafePointer<CVTimeStamp>?) {
        CGLSetCurrentContext(ctx)
        var viewport = [GLint](repeating: 0, count: 4)
        glGetIntegerv(GLenum(GL_VIEWPORT), &viewport)
        var fboId: GLint = 0
        glGetIntegerv(GLenum(GL_DRAW_FRAMEBUFFER_BINDING), &fboId)
        if Self.probe != nil {
            // Self-test: prove read-back works by clearing to grey first.
            glClearColor(0.5, 0.5, 0.5, 1)
            glClear(GLbitfield(GL_COLOR_BUFFER_BIT))
            Self.probeInfo = "fbo \(fboId) viewport \(viewport) grey \(String(format: "%.2f", Self.sampleBrightness(viewport, fbo: fboId))) ctx \(renderCtx != nil)"
        }
        glClearColor(0, 0, 0, 1)
        glClear(GLbitfield(GL_COLOR_BUFFER_BIT))
        if let renderCtx {
            var fbo = mpv_opengl_fbo(fbo: Int32(fboId), w: Int32(viewport[2]), h: Int32(viewport[3]), internal_format: 0)
            var flip: Int32 = 1
            withUnsafeMutablePointer(to: &fbo) { fboPtr in
                withUnsafeMutablePointer(to: &flip) { flipPtr in
                    var params = [
                        mpv_render_param(type: MPV_RENDER_PARAM_OPENGL_FBO, data: UnsafeMutableRawPointer(fboPtr)),
                        mpv_render_param(type: MPV_RENDER_PARAM_FLIP_Y, data: UnsafeMutableRawPointer(flipPtr)),
                        mpv_render_param(),
                    ]
                    mpv_render_context_render(renderCtx, &params)
                }
            }
            if let probe = Self.probe {
                probe(Int(viewport[2]), Int(viewport[3]), Self.sampleBrightness(viewport, fbo: fboId))
            }
        }
        glFlush()
    }

    @MainActor
    fileprivate func create(for player: MPVPlayer) {
        free()
        CGLSetCurrentContext(glContext)
        let apiName = strdup("opengl")
        defer { Darwin.free(apiName) }
        var glInit = mpv_opengl_init_params(get_proc_address: { _, name in
            let sym = CFStringCreateWithCString(kCFAllocatorDefault, name, CFStringBuiltInEncodings.ASCII.rawValue)
            let gl = CFBundleGetBundleWithIdentifier("com.apple.opengl" as CFString)
            return CFBundleGetFunctionPointerForName(gl, sym)
        }, get_proc_address_ctx: nil)
        withUnsafeMutablePointer(to: &glInit) { glInitPtr in
            var params = [
                mpv_render_param(type: MPV_RENDER_PARAM_API_TYPE, data: UnsafeMutableRawPointer(apiName)),
                mpv_render_param(type: MPV_RENDER_PARAM_OPENGL_INIT_PARAMS, data: UnsafeMutableRawPointer(glInitPtr)),
                mpv_render_param(),
            ]
            var ctx: OpaquePointer?
            if mpv_render_context_create(&ctx, player.handle, &params) >= 0 { renderCtx = ctx }
        }
        guard let renderCtx else { return }
        mpv_render_context_set_update_callback(renderCtx, { ctx in
            guard let ctx else { return }
            let layer = Unmanaged<MPVVideoLayer>.fromOpaque(ctx).takeUnretainedValue()
            DispatchQueue.main.async { layer.frameReady() }
        }, Unmanaged.passUnretained(self).toOpaque())
        setNeedsDisplay()
    }

    /// mpv says something changed: ask it what, and draw right away when there's a new frame.
    @MainActor
    func frameReady() {
        guard let renderCtx else { return }
        let flags = mpv_render_context_update(renderCtx)
        if flags & UInt64(MPV_RENDER_UPDATE_FRAME.rawValue) != 0 {
            display()
        }
    }

    @MainActor
    fileprivate func free() {
        guard let ctx = renderCtx else { return }
        CGLSetCurrentContext(glContext)
        mpv_render_context_set_update_callback(ctx, nil, nil)
        mpv_render_context_free(ctx)
        renderCtx = nil
        setNeedsDisplay()
    }
}

struct VideoSurface: NSViewRepresentable {
    let player: MPVPlayer

    func makeNSView(context: Context) -> VideoHost {
        let host = VideoHost()
        host.show(player.videoView)
        return host
    }

    func updateNSView(_ host: VideoHost, context: Context) {
        if host.hosted !== player.videoView || player.videoView.superview !== host { host.show(player.videoView) }
    }

    static func dismantleNSView(_ host: VideoHost, coordinator: ()) {
        // Only let go if the video hasn't already moved on to the next screen.
        if let v = host.hosted, v.superview === host { v.removeFromSuperview() }
    }
}

/// Holds a player's video view and keeps it filling this space.
final class VideoHost: NSView {
    private(set) weak var hosted: MPVGLView?

    override init(frame: NSRect) {
        super.init(frame: frame)
        wantsLayer = true
        layer?.backgroundColor = NSColor.black.cgColor
    }

    required init?(coder: NSCoder) { fatalError() }

    override var isOpaque: Bool { true }

    func show(_ v: MPVGLView) {
        hosted = v
        if v.superview !== self {
            v.removeFromSuperview()
            addSubview(v)
        }
        v.frame = bounds
        v.autoresizingMask = [.width, .height]
        v.videoLayer.setNeedsDisplay()
    }

    override func layout() {
        super.layout()
        if let v = hosted, v.superview === self { v.frame = bounds }
    }
}
