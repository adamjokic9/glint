import AppKit
import SwiftUI
import OpenGL.GL
import OpenGL.GL3
import Libmpv

/// Playback engine built on libmpv (FFmpeg underneath), so it opens every format IPTV
/// providers use: MPEG-TS and HLS live streams, MKV/AVI/MP4 movies and episodes.
@MainActor
final class MPVPlayer: ObservableObject {
    @Published private(set) var position: Double = 0
    @Published private(set) var duration: Double = 0
    @Published private(set) var paused = false
    @Published private(set) var buffering = false
    @Published private(set) var playing = false
    @Published var error: String?
    @Published var volume: Double = 100 { didSet { setDouble("volume", volume) } }

    nonisolated(unsafe) let handle: OpaquePointer
    private let queue = DispatchQueue(label: "glint.mpv.events")
    weak var renderView: MPVGLView?

    init() {
        handle = mpv_create()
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

        mpv_observe_property(handle, 1, "time-pos", MPV_FORMAT_DOUBLE)
        mpv_observe_property(handle, 2, "duration", MPV_FORMAT_DOUBLE)
        mpv_observe_property(handle, 3, "pause", MPV_FORMAT_FLAG)
        mpv_observe_property(handle, 4, "paused-for-cache", MPV_FORMAT_FLAG)
        mpv_observe_property(handle, 5, "core-idle", MPV_FORMAT_FLAG)

        mpv_set_wakeup_callback(handle, { ctx in
            guard let ctx else { return }
            Unmanaged<MPVPlayer>.fromOpaque(ctx).takeUnretainedValue().wake()
        }, Unmanaged.passUnretained(self).toOpaque())
    }

    deinit {
        mpv_set_wakeup_callback(handle, nil, nil)
        queue.sync {}
        let h = handle
        if Thread.isMainThread {
            MainActor.assumeIsolated { renderView?.freeRenderContext() }
        }
        mpv_terminate_destroy(h)
    }

    // MARK: Control

    func load(_ url: URL, start: Double = 0) {
        error = nil
        position = 0; duration = 0
        var args = [url.absoluteString, "replace", "-1"]
        if start > 0 { args.append("start=\(Int(start))") }
        command("loadfile", args)
        setFlag("pause", false)
    }

    func stop() { command("stop", []) ; playing = false }
    func togglePause() { setFlag("pause", !paused) }
    func seek(to seconds: Double) { command("seek", [String(seconds), "absolute"]) }
    func seek(by seconds: Double) { command("seek", [String(seconds), "relative"]) }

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

    nonisolated private func wake() {
        let h = handle
        queue.async { [weak self] in
            while true {
                guard let ev = mpv_wait_event(h, 0)?.pointee, ev.event_id != MPV_EVENT_NONE else { break }
                switch ev.event_id {
                case MPV_EVENT_PROPERTY_CHANGE:
                    guard let p = UnsafePointer<mpv_event_property>(OpaquePointer(ev.data))?.pointee else { continue }
                    let name = String(cString: p.name)
                    var dbl: Double?
                    var flag: Bool?
                    if p.format == MPV_FORMAT_DOUBLE, let d = p.data { dbl = d.assumingMemoryBound(to: Double.self).pointee }
                    if p.format == MPV_FORMAT_FLAG, let d = p.data { flag = d.assumingMemoryBound(to: Int32.self).pointee != 0 }
                    Task { @MainActor in self?.apply(name, dbl, flag) }
                case MPV_EVENT_FILE_LOADED:
                    Task { @MainActor in self?.playing = true; self?.error = nil }
                case MPV_EVENT_END_FILE:
                    if let e = UnsafePointer<mpv_event_end_file>(OpaquePointer(ev.data))?.pointee,
                       e.reason == MPV_END_FILE_REASON_ERROR {
                        let msg = String(cString: mpv_error_string(e.error))
                        Task { @MainActor in
                            self?.playing = false
                            self?.error = "This stream couldn't be played (\(msg))."
                        }
                    }
                default:
                    break
                }
            }
        }
    }

    private func apply(_ name: String, _ dbl: Double?, _ flag: Bool?) {
        switch name {
        case "time-pos": position = dbl ?? 0
        case "duration": duration = dbl ?? 0
        case "pause": paused = flag ?? false
        case "paused-for-cache": buffering = flag ?? false
        case "core-idle": if flag == true && playing && !paused { buffering = true } else if flag == false { buffering = false }
        default: break
        }
    }
}

// MARK: - Video surface

/// OpenGL surface that libmpv renders into. Only one is attached to a player at a time.
final class MPVGLView: NSOpenGLView {
    weak var player: MPVPlayer?
    private var renderCtx: OpaquePointer?

    override class func defaultPixelFormat() -> NSOpenGLPixelFormat {
        let attrs: [NSOpenGLPixelFormatAttribute] = [
            UInt32(NSOpenGLPFAOpenGLProfile), UInt32(NSOpenGLProfileVersion3_2Core),
            UInt32(NSOpenGLPFADoubleBuffer),
            UInt32(NSOpenGLPFAAccelerated),
            UInt32(NSOpenGLPFAAllowOfflineRenderers),
            UInt32(NSOpenGLPFAColorSize), 32,
            0,
        ]
        return NSOpenGLPixelFormat(attributes: attrs)!
    }

    override init(frame: NSRect, pixelFormat: NSOpenGLPixelFormat?) {
        super.init(frame: frame, pixelFormat: pixelFormat ?? Self.defaultPixelFormat())!
        wantsBestResolutionOpenGLSurface = true
        autoresizingMask = [.width, .height]
        var swap: GLint = 1
        openGLContext?.setValues(&swap, for: .swapInterval)
    }

    required init?(coder: NSCoder) { fatalError() }

    override var isOpaque: Bool { true }
    override var acceptsFirstResponder: Bool { false }

    @MainActor
    func attach(to player: MPVPlayer) {
        if player.renderView === self, renderCtx != nil { return }
        player.renderView?.freeRenderContext()
        self.player = player
        player.renderView = self
        openGLContext?.makeCurrentContext()

        let apiName = strdup("opengl")
        defer { free(apiName) }
        let api = UnsafeMutableRawPointer(apiName)
        var glInit = mpv_opengl_init_params(get_proc_address: { _, name in
            let sym = CFStringCreateWithCString(kCFAllocatorDefault, name, CFStringBuiltInEncodings.ASCII.rawValue)
            let gl = CFBundleGetBundleWithIdentifier("com.apple.opengl" as CFString)
            return CFBundleGetFunctionPointerForName(gl, sym)
        }, get_proc_address_ctx: nil)

        withUnsafeMutablePointer(to: &glInit) { glInitPtr in
            var params = [
                mpv_render_param(type: MPV_RENDER_PARAM_API_TYPE, data: api),
                mpv_render_param(type: MPV_RENDER_PARAM_OPENGL_INIT_PARAMS, data: UnsafeMutableRawPointer(glInitPtr)),
                mpv_render_param(),
            ]
            var ctx: OpaquePointer?
            if mpv_render_context_create(&ctx, player.handle, &params) >= 0 { renderCtx = ctx }
        }
        guard let renderCtx else { return }
        mpv_render_context_set_update_callback(renderCtx, { ctx in
            guard let ctx else { return }
            let view = Unmanaged<MPVGLView>.fromOpaque(ctx).takeUnretainedValue()
            DispatchQueue.main.async { view.needsDisplay = true }
        }, Unmanaged.passUnretained(self).toOpaque())
    }

    @MainActor
    func freeRenderContext() {
        guard let ctx = renderCtx else { return }
        openGLContext?.makeCurrentContext()
        mpv_render_context_set_update_callback(ctx, nil, nil)
        mpv_render_context_free(ctx)
        renderCtx = nil
        if player?.renderView === self { player?.renderView = nil }
    }

    override func draw(_ dirtyRect: NSRect) {
        guard let renderCtx, let gl = openGLContext else { return }
        gl.makeCurrentContext()
        let size = convertToBacking(bounds).size
        glViewport(0, 0, GLsizei(size.width), GLsizei(size.height))
        glClearColor(0, 0, 0, 1)
        glClear(GLbitfield(GL_COLOR_BUFFER_BIT))
        var fboId: GLint = 0
        glGetIntegerv(GLenum(GL_FRAMEBUFFER_BINDING), &fboId)
        var fbo = mpv_opengl_fbo(fbo: Int32(fboId), w: Int32(size.width), h: Int32(size.height), internal_format: 0)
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
        gl.flushBuffer()
    }

    override func reshape() {
        super.reshape()
        needsDisplay = true
    }
}

struct VideoSurface: NSViewRepresentable {
    let player: MPVPlayer

    func makeNSView(context: Context) -> MPVGLView {
        let v = MPVGLView(frame: .zero, pixelFormat: nil)
        v.attach(to: player)
        return v
    }

    func updateNSView(_ v: MPVGLView, context: Context) {
        if v.player !== player { v.attach(to: player) }
    }

    static func dismantleNSView(_ v: MPVGLView, coordinator: ()) {
        v.freeRenderContext()
    }
}
