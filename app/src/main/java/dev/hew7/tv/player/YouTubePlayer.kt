package dev.hew7.tv.player

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.hew7.tv.core.net.YouTubeLink
import dev.hew7.tv.core.net.YouTubeTarget

/**
 * A channel whose link is a YouTube video or live channel, in YouTube's own embedded player (the
 * one websites use, which YouTube allows), full screen.
 *
 * The web view is locked down: no access to files or the app, no windows, no navigating anywhere;
 * the only page is a few lines of our own holding YouTube's player for [target], and the only
 * things it can tell the app are "this can't be embedded" (by a private address the app catches).
 * YouTube's control bar is off: Hew7 TV's own controls are used, and (as YouTube requires) nothing
 * is ever drawn over the player: the info bar makes room beside it (see PlayerScreen).
 */
@SuppressLint("SetJavaScriptEnabled") // YouTube's player is a JavaScript player; nothing of the app is exposed to it.
@Composable
fun YouTubePlayer(
    target: YouTubeTarget,
    control: YouTubeControl,
    onPlaying: () -> Unit,
    onCantEmbed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cantEmbed by rememberUpdatedState(onCantEmbed)
    val playing by rememberUpdatedState(onPlaying)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val page = remember(target) { page(YouTubeLink.embedUrl(target)) }
    // The web view, kept across redraws (it's made once, in factory).
    val holder = remember { arrayOfNulls<WebView>(1) }
    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { context ->
            // Touches pass through to Hew7 TV's own controls (tap for the info bar, swipe to change
            // channel), so YouTube's overlay doesn't come up over the picture.
            object : WebView(context) {
                override fun dispatchTouchEvent(event: android.view.MotionEvent?): Boolean = false
            }.apply {
                setBackgroundColor(Color.BLACK)
                with(settings) {
                    javaScriptEnabled = true
                    domStorageEnabled = true // the player keeps its settings there
                    mediaPlaybackRequiresUserGesture = false
                    allowFileAccess = false
                    allowContentAccess = false
                    setSupportMultipleWindows(false)
                    javaScriptCanOpenWindowsAutomatically = false
                    setGeolocationEnabled(false)
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    safeBrowsingEnabled = true
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url
                        when {
                            url.scheme == ERROR_SCHEME -> cantEmbed()
                            // The picture is showing: the view appears (until then the channel's own
                            // "Loading…" shows on black, so nothing ever covers YouTube's player).
                            url.scheme == PLAYING_SCHEME -> { view.visibility = android.view.View.VISIBLE; playing() }
                            // YouTube's logo and links: to the YouTube app, never inside this view.
                            request.isForMainFrame && request.hasGesture() && url.scheme == "https" &&
                                url.host?.let(YouTubeLink::isYouTube) == true -> openOnYouTube(view.context, url.toString())
                        }
                        return true
                    }
                }
                // The remote stays with the channel player (Left/Right change channel, Back leaves);
                // touch reaches YouTube's controls without focus.
                isFocusable = false
                visibility = android.view.View.INVISIBLE
                loadDataWithBaseURL("${YouTubeLink.ORIGIN}/", page, "text/html", "utf-8", null)
                holder[0] = this
                control.view = this
            }
        },
    )
    // Leaving the app pauses YouTube with it; the view is destroyed with the screen.
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> holder[0]?.onPause()
                Lifecycle.Event.ON_START -> holder[0]?.onResume()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            holder[0]?.apply { stopLoading(); loadUrl("about:blank"); destroy() }
            holder[0] = null
            control.view = null
        }
    }
}

/** Lets the channel player's play/pause button pause and resume YouTube's player (YouTube's own player API). */
class YouTubeControl {
    internal var view: WebView? = null

    fun setPlaying(play: Boolean) {
        view?.evaluateJavascript(if (play) "window.ytp && ytp.playVideo()" else "window.ytp && ytp.pauseVideo()", null)
    }
}

/** Opens [url] (a youtube.com address) in the YouTube app, or a browser. False when nothing can. */
fun openOnYouTube(context: Context, url: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: ActivityNotFoundException) {
    false
}

/** The address the page uses to say YouTube won't play this video embedded (owner's choice, or gone). */
private const val ERROR_SCHEME = "hew7-youtube-error"

/** The address the page uses to say the picture has started. */
private const val PLAYING_SCHEME = "hew7-youtube-playing"

/**
 * The page: YouTube's player filling the screen, and YouTube's player API only to start it and to
 * hear about errors. [embed] is built from checked ids only (YouTubeLink).
 */
private fun page(embed: String) = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}iframe{position:fixed;inset:0;width:100%;height:100%;border:0}</style>
</head><body>
<iframe id="p" src="$embed" allow="autoplay; encrypted-media; picture-in-picture" referrerpolicy="strict-origin-when-cross-origin" allowfullscreen></iframe>
<script src="https://www.youtube.com/iframe_api"></script>
<script>
function onYouTubeIframeAPIReady() {
  var told = false;
  window.ytp = new YT.Player('p', { events: {
    onReady: function (e) { e.target.playVideo(); },
    onStateChange: function (e) { if (e.data === 1 && !told) { told = true; location.href = '$PLAYING_SCHEME://'; } },
    onError: function (e) { location.href = '$ERROR_SCHEME://' + Number(e.data); }
  }});
}
</script>
</body></html>"""
