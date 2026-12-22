package app.adamtv.tv.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AColor
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.util.Log
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner

/**
 * Plays a YouTube trailer muted behind the browse preview (Android only; Windows has its own).
 * One WebView with YouTube's embed player is kept for the whole app and reused for every title:
 * switching trailers is a JavaScript call, not a page load. It never takes D-pad focus.
 * [videos] null = stopped. [onPlaying] says when frames are actually showing, so the still image
 * stays up until then.
 */
@Composable
fun TrailerSurface(videos: List<String>?, muted: Boolean, modifier: Modifier = Modifier, onPlaying: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val cb by rememberUpdatedState(onPlaying)
    // A new one after Android has closed the WebView's process (it does that when memory runs low).
    val web = remember(TrailerWeb.generation.intValue) { TrailerWeb.get(ctx.applicationContext) }
    DisposableEffect(web) {
        web.listener = { cb(it) }
        onDispose { web.stop(); web.listener = null; (web.view.parent as? ViewGroup)?.removeView(web.view) }
    }
    LaunchedEffect(web, videos) { if (videos.isNullOrEmpty()) web.stop() else web.play(videos, muted) }
    LaunchedEffect(web, muted) { web.setMuted(muted) }
    // Stop when the app goes to the background (Home button, screensaver).
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, web) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) { web.stop(); cb(false) } }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    androidx.compose.runtime.key(web) { AndroidView(
        factory = { c ->
            FrameLayout(c).apply {
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                isFocusable = false
                (web.view.parent as? ViewGroup)?.removeView(web.view)
                addView(web.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
        },
        modifier = modifier,
    ) }
}

/** The shared WebView and the little page that drives YouTube's IFrame player. */
@SuppressLint("SetJavaScriptEnabled")
private class TrailerWeb private constructor(ctx: Context) {
    val view: WebView = WebView(ctx)
    var listener: ((Boolean) -> Unit)? = null
    /** The WebView is destroyed: calls on it do nothing until the screen has picked up a new one. */
    private var dead = false
    /** YouTube's player has loaded and takes commands. */
    private var ready = false
    private var loadedAt = 0L
    private var wanted: Pair<List<String>, Boolean>? = null
    private val main = Handler(Looper.getMainLooper())

    init {
        view.isFocusable = false
        view.isFocusableInTouchMode = false
        view.setBackgroundColor(AColor.BLACK)
        view.isVerticalScrollBarEnabled = false
        view.isHorizontalScrollBarEnabled = false
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        view.settings.apply {
            javaScriptEnabled = true
            mediaPlaybackRequiresUserGesture = false
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            loadWithOverviewMode = true
            useWideViewPort = true
        }
        view.webChromeClient = WebChromeClient()
        view.webViewClient = object : WebViewClient() {
            // Without this Android closes the whole app when the WebView's process dies.
            @android.annotation.TargetApi(26)
            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                Log.w("ATV", "Trailer WebView process gone, crashed=${detail.didCrash()}")
                dead = true
                listener?.invoke(false)
                (v.parent as? ViewGroup)?.removeView(v)
                v.destroy()
                if (one === this@TrailerWeb) one = null
                generation.intValue++
                return true
            }
        }
        view.addJavascriptInterface(object {
            @JavascriptInterface fun state(s: String) { main.post { onState(s) } }
        }, "ATV")
        loadPage()
    }

    private fun loadPage() {
        ready = false
        loadedAt = SystemClock.elapsedRealtime()
        // YouTube's embed refuses pages without an origin/referrer (error 153), so give the page one.
        view.loadDataWithBaseURL(ORIGIN + "/", PAGE, "text/html", "utf-8", null)
    }

    private fun onState(s: String) {
        if (dead) return
        if (s != "ready") main.removeCallbacks(watchdog)   // playing, ended or refused: it answers
        when {
            s == "ready" -> { ready = true; wanted?.let { start(it.first, it.second) } }
            s.startsWith("error") || s == "offline" -> Log.w("ATV", "Trailer: $s")
        }
        listener?.invoke(s == "playing")
    }

    fun play(ids: List<String>, muted: Boolean) {
        if (dead) return
        wanted = ids to muted
        view.onResume()
        main.removeCallbacks(watchdog)
        main.postDelayed(watchdog, 8_000)
        if (ready) start(ids, muted)
        // The page is loaded once per run. When that went wrong (seen on Adam's Fire Stick after an
        // update), trailers stayed off until ATV was restarted: load it again.
        else if (SystemClock.elapsedRealtime() - loadedAt > 10_000) loadPage()
    }

    /** Nothing after 8 seconds on one title: YouTube's player is stuck, so start it afresh (once per title). */
    private val watchdog = Runnable {
        if (!dead && wanted != null) { Log.w("ATV", "Trailer player stuck (ready=$ready), loading it again"); loadPage() }
    }

    private fun start(ids: List<String>, muted: Boolean) {
        val arr = ids.joinToString(",", "[", "]") { "'" + it.filter { c -> c.isLetterOrDigit() || c == '-' || c == '_' } + "'" }
        view.evaluateJavascript("play($arr,$muted)", null)
    }

    fun stop() {
        wanted = null
        main.removeCallbacks(watchdog)
        if (dead) return
        if (ready) view.evaluateJavascript("stop()", null)
        listener?.invoke(false)
    }

    fun setMuted(m: Boolean) { wanted = wanted?.copy(second = m); if (!dead && ready) view.evaluateJavascript("setMuted($m)", null) }

    companion object {
        private var one: TrailerWeb? = null
        /** Goes up each time the WebView has to be made again. */
        val generation = mutableIntStateOf(0)
        fun get(ctx: Context): TrailerWeb = one ?: TrailerWeb(ctx).also { one = it }

        private const val ORIGIN = "https://atv.app"

        // The iframe is drawn taller than its box and cropped, so YouTube's title bar and logo fall
        // outside: the 16:9 video sits in the middle, exactly filling the box.
        private val PAGE = """
<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}
#w{position:absolute;left:0;right:0;top:-30%;bottom:-30%;pointer-events:none}#p{width:100%;height:100%}</style></head>
<body><div id="w"><div id="p"></div></div>
<script>
var player=null,ready=false,list=[],idx=0;
function onYouTubeIframeAPIReady(){
  player=new YT.Player('p',{width:'100%',height:'100%',
    playerVars:{autoplay:1,controls:0,disablekb:1,fs:0,iv_load_policy:3,modestbranding:1,playsinline:1,rel:0,cc_load_policy:0,origin:'$ORIGIN'},
    events:{
      onReady:function(){ready=true;ATV.state('ready');},
      onStateChange:function(e){if(e.data==1){ATV.state('playing');}else if(e.data==0){ATV.state('ended');}},
      onError:function(e){idx++;if(idx<list.length){player.loadVideoById(list[idx]);}else{ATV.state('error '+e.data);}}
    }});
}
function play(ids,m){if(!ready)return;list=ids;idx=0;
  if(m){player.mute();}else{player.unMute();player.setVolume(70);}
  player.loadVideoById(ids[0]);}
function stop(){if(ready){player.stopVideo();}}
function setMuted(m){if(!ready)return;if(m){player.mute();}else{player.unMute();}}
</script>
<script src="https://www.youtube.com/iframe_api" onerror="ATV.state('offline')"></script>
</body></html>
""".trimIndent()
    }
}
