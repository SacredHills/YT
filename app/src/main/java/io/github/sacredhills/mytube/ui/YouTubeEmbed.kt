package io.github.sacredhills.mytube.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay

/** YouTube wants to know which app is showing its player; this stands in for a web address. */
private const val ORIGIN = "https://io.github.sacredhills.mytube"

/** If the player hasn't come up by now, it isn't going to. */
private const val READY_MS = 12_000L

private class Bridge(val ready: () -> Unit, val failed: (Int) -> Unit) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onReady() {
        main.post(ready)
    }

    @JavascriptInterface
    fun onError(code: Int) {
        main.post { failed(code) }
    }
}

private fun page(id: String, start: Long) = """
<!DOCTYPE html>
<html><head><meta name="viewport" content="width=device-width, initial-scale=1">
<style>html,body{margin:0;padding:0;background:#000}iframe{position:fixed;top:0;left:0;width:100vw;height:100vh;border:0}</style></head>
<body>
<iframe id="player" referrerpolicy="strict-origin" allow="autoplay; encrypted-media"
  src="https://www.youtube.com/embed/$id?enablejsapi=1&autoplay=1&playsinline=1&fs=0&rel=0&start=$start&origin=$ORIGIN"></iframe>
<script src="https://www.youtube.com/iframe_api"></script>
<script>
var player;
function onYouTubeIframeAPIReady() {
  player = new YT.Player('player', { events: {
    onReady: function (e) { App.onReady(); e.target.playVideo(); },
    onError: function (e) { App.onError(e.data); }
  }});
}
</script>
</body></html>
"""

/** YouTube's own player in a web view. [onFailed] is called when it can't show this video. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeEmbed(
    videoId: String,
    startMs: Long,
    onReady: () -> Unit,
    onFailed: (String) -> Unit,
    onProgress: (position: Long, duration: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var view by remember { mutableStateOf<WebView?>(null) }
    var ready by remember(videoId) { mutableStateOf(false) }
    val failed by rememberUpdatedState(onFailed)
    val shown by rememberUpdatedState(onReady)
    val progress by rememberUpdatedState(onProgress)

    // The player only answers when asked, so ask every few seconds.
    LaunchedEffect(videoId) {
        while (true) {
            delay(3_000)
            view?.evaluateJavascript(
                "window.player && player.getDuration ? player.getCurrentTime() + ' ' + player.getDuration() : ''"
            ) { answer ->
                val times = answer.trim('"').split(' ').mapNotNull { it.toDoubleOrNull() }
                if (times.size == 2 && times[0] > 0 && times[1] > 0) {
                    progress((times[0] * 1000).toLong(), (times[1] * 1000).toLong())
                }
            }
        }
    }

    LaunchedEffect(videoId) {
        delay(READY_MS)
        if (!ready) failed("it did not load")
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        view?.evaluateJavascript("if (window.player && player.pauseVideo) player.pauseVideo()", null)
    }
    key(videoId) {
        AndroidView(
            modifier = modifier,
            factory = { context ->
                WebView(context).apply {
                    // Without these a web view sizes itself to its page, and a page that asks for
                    // "100% height" of that ends up with none: a black box.
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    setBackgroundColor(Color.BLACK)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    webChromeClient = WebChromeClient()
                    // Links in the player would leave the video; they stay shut.
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                            request.isForMainFrame
                    }
                    addJavascriptInterface(
                        Bridge(
                            ready = { ready = true; shown() },
                            failed = { code -> failed("error $code") },
                        ),
                        "App",
                    )
                    loadDataWithBaseURL(ORIGIN, page(videoId, startMs / 1000), "text/html", "utf-8", null)
                    view = this
                }
            },
            onRelease = {
                view = null
                it.destroy()
            },
        )
    }
}
