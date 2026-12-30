package app.liverelay.android

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import app.liverelay.core.donations.DonationMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer

/** A GIF moves from Android 9 on; before that its first picture is shown. */
@Composable fun MovingImage(name: String, load: () -> ByteArray?, modifier: Modifier) {
    var picture by remember(name) { mutableStateOf<Drawable?>(null) }
    LaunchedEffect(name) { picture = withContext(Dispatchers.IO) { runCatching { load()?.let(::read) }.getOrNull() } }
    DisposableEffect(picture) { val p = picture; if (Build.VERSION.SDK_INT >= 28 && p is AnimatedImageDrawable) { p.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE; p.start() }; onDispose { if (Build.VERSION.SDK_INT >= 28 && p is AnimatedImageDrawable) p.stop() } }
    AndroidView({ ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER; importantForAccessibility = ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO } }, modifier) { it.setImageDrawable(picture) }
}
/** Nothing larger than the screen shows it: a photograph as a picture would otherwise fill the memory. */
private const val LARGEST = 720
private fun read(b: ByteArray): Drawable? = if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(b))) { d, info, _ -> val most = maxOf(info.size.width, info.size.height); if (most > LARGEST) d.setTargetSize((info.size.width * LARGEST / most).coerceAtLeast(1), (info.size.height * LARGEST / most).coerceAtLeast(1)) }
    else { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(b, 0, b.size, o); val p = BitmapFactory.Options().apply { inSampleSize = (maxOf(o.outWidth, o.outHeight) / LARGEST).coerceAtLeast(1) }; BitmapFactory.decodeByteArray(b, 0, b.size, p)?.let { @Suppress("DEPRECATION") BitmapDrawable(it) } }

/** Plays a video of a donation. YouTube allows that only in its own player, so a small page holds it; nothing else can be opened from there. */
@SuppressLint("SetJavaScriptEnabled") @Composable fun DonationVideo(media: DonationMedia, volume: Int, ended: (String?) -> Unit, modifier: Modifier) { val done by rememberUpdatedState(ended)
    AndroidView({ c: Context -> WebView(c).apply {
        // With the default (as high as its content) a page is laid out with a height of 0: the sound plays and the picture stays black.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(android.graphics.Color.BLACK); isVerticalScrollBarEnabled = false; isHorizontalScrollBarEnabled = false
        settings.apply { javaScriptEnabled = true; mediaPlaybackRequiresUserGesture = false; allowFileAccess = false; allowContentAccess = false; setGeolocationEnabled(false) }
        webViewClient = object : WebViewClient() { override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true }
        addJavascriptInterface(Told { t -> post { done(t.ifEmpty { null }) } }, "LiveRelay")
        loadDataWithBaseURL("https://app.liverelay/", page(media, volume.coerceIn(0, 100)), "text/html", "utf-8", null)
    } }, modifier, onRelease = { it.removeJavascriptInterface("LiveRelay"); it.stopLoading(); it.destroy() })
}
private class Told(private val tell: (String) -> Unit) { @JavascriptInterface fun ended(why: String) = tell(why.take(80)) }

/** The address was checked when it came ([DonationMedia.valid]); a YouTube number has only letters, digits, - and _. */
private fun page(m: DonationMedia, volume: Int): String { val tube = m.youTube
    val body = if (tube != null) """<div id="p"></div><script src="https://www.youtube.com/iframe_api"></script><script>
        function onYouTubeIframeAPIReady(){new YT.Player('p',{width:'100%',height:'100%',videoId:'$tube',playerVars:{autoplay:1,playsinline:1,controls:0,rel:0,origin:'https://app.liverelay'},events:{
            onReady:function(e){e.target.setVolume($volume);e.target.playVideo()},onStateChange:function(e){if(e.data===1)on=true;if(e.data===0)LiveRelay.ended('')},onError:function(e){LiveRelay.ended('YouTube does not play it here ('+e.data+')')}}})}</script>"""
    else """<video id="v" src="${m.url.replace("&", "&amp;")}" autoplay playsinline></video><script>var v=document.getElementById('v');v.volume=${volume / 100.0};
        v.onplaying=function(){on=true};v.onended=function(){LiveRelay.ended('')};v.onerror=function(){LiveRelay.ended('it cannot be played')}</script>"""
    return """<!doctype html><html><head><meta name="viewport" content="width=device-width"><style>html,body{margin:0;height:100%;background:#000;overflow:hidden}video,iframe{width:100%;height:100%;border:0}</style>
        <script>var on=false;setTimeout(function(){if(!on)LiveRelay.ended('it did not start')},20000)</script></head><body>$body</body></html>""" }
