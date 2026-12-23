import SwiftUI
import WebKit

/// One title as the browse preview needs it.
struct PreviewTitle: Equatable {
    let kind: String      // "vod" or "series"
    let id: String
    let tmdb: String
    let name: String
    let year: Int
    let meta: String
    let poster: String
    var plot = ""
    var key: String { kind + ":" + id }
}

/// Netflix-style preview above the Movies and Series grids: the hovered title with its TMDB
/// backdrop, and after about 1.5 s on the same poster its trailer, muted unless Settings says
/// otherwise. Moving to another poster or leaving the grid stops it at once.
struct PreviewHero: View {
    let title: PreviewTitle?
    let active: Bool
    @EnvironmentObject var settings: AppSettings
    @State private var info: TrailerInfo?
    @State private var videos: [String]?
    @State private var playing = false

    static let height: CGFloat = 220

    var body: some View {
        let showVideo = playing && videos != nil
        ZStack(alignment: .leading) {
            HStack(spacing: 0) {
                Spacer(minLength: 0)
                ZStack {
                    TrailerWebView(videos: videos, muted: !settings.trailerSound) { p in playing = p }
                    ZStack {
                        Theme.background
                        if let b = info?.backdrop, !b.isEmpty {
                            RemoteImage(url: b, maxPixel: 780, contentMode: .fill)
                        } else if let p = title?.poster, !p.isEmpty {
                            HStack { Spacer(); RemoteImage(url: p, maxPixel: 300, contentMode: .fill).aspectRatio(2 / 3, contentMode: .fit) }
                        }
                    }
                    .opacity(showVideo ? 0 : 1)
                    .animation(.easeInOut(duration: 0.35), value: showVideo)
                    // Fade the picture's left edge into the panel so the text stays readable.
                    HStack {
                        LinearGradient(colors: [Theme.background, .clear], startPoint: .leading, endPoint: .trailing).frame(width: 160)
                        Spacer()
                    }
                }
                .frame(width: Self.height * 16 / 9, height: Self.height)
                .clipped()
            }
            if let t = title {
                VStack(alignment: .leading, spacing: 6) {
                    Text(t.name).font(.system(size: 24, weight: .heavy)).lineLimit(2)
                    if !t.meta.isEmpty { Text(t.meta).font(.system(size: 12, weight: .semibold)).foregroundStyle(Theme.label) }
                    let plot = (info?.overview).flatMap { $0.isEmpty ? nil : $0 } ?? t.plot
                    Text(plot).font(.system(size: 13)).foregroundStyle(Theme.text.opacity(0.8)).lineLimit(4)
                    if showVideo && !settings.trailerSound {
                        Text("Trailer · muted").font(.system(size: 11)).foregroundStyle(Theme.textDim)
                    }
                }
                .frame(maxWidth: 440, alignment: .leading)
                .padding(.horizontal, 20)
            }
        }
        .frame(height: Self.height)
        .background(Theme.background)
        .clipShape(RoundedRectangle(cornerRadius: 16))
        .overlay(RoundedRectangle(cornerRadius: 16).stroke(Theme.stroke, lineWidth: 1))
        .task(id: (title?.key ?? "") + (active ? "|on" : "|off")) {
            videos = nil; playing = false
            guard let t = title else { return }
            info = await Trailers.shared.cached(t.key)
            let start = Date()
            try? await Task.sleep(for: .milliseconds(300))
            if Task.isCancelled { return }
            let found = await Trailers.shared.lookup(kind: t.kind, id: t.id, tmdb: t.tmdb, name: t.name, year: t.year, key: Trending.apiKey())
            if Task.isCancelled { return }
            info = found
            guard active else { return }
            let wait = 1.5 - Date().timeIntervalSince(start)
            if wait > 0 { try? await Task.sleep(for: .seconds(wait)) }
            if Task.isCancelled { return }
            videos = found.youtube.isEmpty ? nil : found.youtube
        }
    }
}

/// YouTube's embed player in a WKWebView, reused for every title: switching trailers is a
/// JavaScript call, not a page load. It never takes clicks or keyboard focus.
struct TrailerWebView: NSViewRepresentable {
    let videos: [String]?
    let muted: Bool
    var onPlaying: (Bool) -> Void

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeNSView(context: Context) -> WKWebView {
        let cfg = WKWebViewConfiguration()
        cfg.mediaTypesRequiringUserActionForPlayback = []
        cfg.userContentController.add(context.coordinator, name: "atv")
        let web = PassiveWebView(frame: .zero, configuration: cfg)
        web.setValue(false, forKey: "drawsBackground")
        web.navigationDelegate = context.coordinator
        context.coordinator.web = web
        context.coordinator.loadPage()
        return web
    }

    func updateNSView(_ web: WKWebView, context: Context) {
        let c = context.coordinator
        c.onPlaying = onPlaying
        if c.videos != videos {
            c.videos = videos
            if let v = videos, !v.isEmpty { c.play(v, muted: muted) } else {
                c.wanted = nil
                web.evaluateJavaScript("stop()")
                onPlaying(false)
            }
        }
        if c.muted != muted { c.muted = muted; c.wanted?.muted = muted; web.evaluateJavaScript("setMuted(\(muted))") }
    }

    static func dismantleNSView(_ web: WKWebView, coordinator: Coordinator) {
        web.evaluateJavaScript("stop()")
        web.configuration.userContentController.removeScriptMessageHandler(forName: "atv")
    }

    final class Coordinator: NSObject, WKScriptMessageHandler, WKNavigationDelegate {
        weak var web: WKWebView?
        var videos: [String]?
        var muted = true
        var onPlaying: (Bool) -> Void = { _ in }
        /// YouTube's player has loaded and takes commands.
        private var ready = false
        private var loadedAt = Date.distantPast
        var wanted: (ids: [String], muted: Bool)? { didSet { if wanted == nil { watchdog?.cancel() } } }
        private var watchdog: Task<Void, Never>?

        func loadPage() {
            ready = false
            loadedAt = Date()
            // YouTube's embed refuses pages without an origin/referrer (error 153), so give the page one.
            web?.loadHTMLString(TrailerWebView.page, baseURL: URL(string: TrailerWebView.origin + "/"))
        }

        func play(_ ids: [String], muted: Bool) {
            wanted = (ids, muted)
            if ready { start(ids, muted: muted) }
            // YouTube couldn't be reached when the page loaded (Wi-Fi not back yet after sleep): try again.
            else if Date().timeIntervalSince(loadedAt) > 10 { loadPage() }
            // Nothing after 8 seconds on one title: the player is stuck, so start it afresh (once per title).
            watchdog?.cancel()
            watchdog = Task { [weak self] in
                try? await Task.sleep(for: .seconds(8))
                if !Task.isCancelled, let self, self.wanted != nil { self.loadPage() }
            }
        }

        private func start(_ ids: [String], muted: Bool) {
            let arr = ids.map { "'" + $0.filter { $0.isLetter || $0.isNumber || $0 == "-" || $0 == "_" } + "'" }.joined(separator: ",")
            web?.evaluateJavaScript("play([\(arr)],\(muted))")
        }

        /// macOS closed the web page's process (low memory): start it again.
        func webViewWebContentProcessDidTerminate(_ webView: WKWebView) { onPlaying(false); loadPage() }
        func userContentController(_ ucc: WKUserContentController, didReceive message: WKScriptMessage) {
            let s = message.body as? String ?? ""
            if s == "ready" { ready = true; if let w = wanted { start(w.ids, muted: w.muted) } }
            else { watchdog?.cancel() }   // playing, ended or refused: it answers
            onPlaying(s == "playing")
        }
    }

    /// Lets clicks and hovers fall through to the poster grid around it.
    final class PassiveWebView: WKWebView {
        override func hitTest(_ point: NSPoint) -> NSView? { nil }
        override var acceptsFirstResponder: Bool { false }
    }

    static let origin = "https://atv.app"

    // The iframe is drawn taller than its box and cropped, so YouTube's title bar and logo fall
    // outside: the 16:9 video sits in the middle, exactly filling the box.
    static let page = """
    <!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
    <style>html,body{margin:0;height:100%;background:transparent;overflow:hidden}
    #w{position:absolute;left:0;right:0;top:-30%;bottom:-30%;pointer-events:none}#p{width:100%;height:100%}</style></head>
    <body><div id="w"><div id="p"></div></div>
    <script>
    var player=null,ready=false,list=[],idx=0;
    function send(s){window.webkit.messageHandlers.atv.postMessage(s);}
    function onYouTubeIframeAPIReady(){
      player=new YT.Player('p',{width:'100%',height:'100%',
        playerVars:{autoplay:1,controls:0,disablekb:1,fs:0,iv_load_policy:3,modestbranding:1,playsinline:1,rel:0,cc_load_policy:0,origin:'\(origin)'},
        events:{
          onReady:function(){ready=true;send('ready');},
          onStateChange:function(e){if(e.data==1){send('playing');}else if(e.data==0){send('ended');}},
          onError:function(e){idx++;if(idx<list.length){player.loadVideoById(list[idx]);}else{send('error');}}
        }});
    }
    function play(ids,m){if(!ready)return;list=ids;idx=0;
      if(m){player.mute();}else{player.unMute();player.setVolume(70);}
      player.loadVideoById(ids[0]);}
    function stop(){if(ready){player.stopVideo();}}
    function setMuted(m){if(!ready)return;if(m){player.mute();}else{player.unMute();}}
    </script>
    <script src="https://www.youtube.com/iframe_api"></script>
    </body></html>
    """
}
