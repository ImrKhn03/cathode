package io.github.imrkhn03.cathode.tv.web

import io.github.imrkhn03.cathode.stick.core.YOUTUBE_PACKAGE
import io.github.imrkhn03.cathode.stick.stick
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.net.URL
import java.net.HttpURLConnection
import java.io.IOException
import io.github.imrkhn03.cathode.stick.core.youTubeTvVideoId
import io.github.imrkhn03.cathode.stick.core.youTubeThumbnailUrl
import android.graphics.BitmapFactory
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import io.github.imrkhn03.cathode.stick.core.YOUTUBE_TV_URL
import io.github.imrkhn03.cathode.stick.core.tvUserAgent
import io.github.imrkhn03.cathode.stick.core.webNavigationAllowed
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONObject

/**
 * A TV web app, YouTube's above all, full screen and driven by the D-pad. The page is told it runs on a
 * television so it sends its ten-foot interface, and it may only move between secure pages.
 */
class WebAppActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var session: MediaSession
    private var watcher: Job? = null
    private var fullScreen: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        web = buildWebView()
        setContentView(FrameLayout(this).apply { addView(web, MATCH) })
        session = MediaSession(this, "Cathode web").apply { setCallback(controls) }
        onBackPressedDispatcher.addCallback(this, back)
        load(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.data != null) load(intent)
    }

    override fun onResume() {
        super.onResume()
        stick.recents.ownScreen = YOUTUBE_PACKAGE
        web.onResume()
        session.isActive = true
        watcher = lifecycleScope.launch {
            while (isActive) {
                readPlayback()
                delay(WATCH_MS)
            }
        }
    }

    override fun onPause() {
        if (stick.recents.ownScreen == YOUTUBE_PACKAGE) stick.recents.ownScreen = null
        watcher?.cancel()
        web.onPause()
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        session.release()
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
        super.onDestroy()
    }

    private fun load(intent: Intent) {
        web.loadUrl(intent.dataString?.takeIf(::webNavigationAllowed) ?: YOUTUBE_TV_URL)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(): WebView = WebView(this).apply {
        WebView.setWebContentsDebuggingEnabled(applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        isFocusable = true
        isFocusableInTouchMode = true
        setBackgroundColor(android.graphics.Color.BLACK)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(false)
            loadWithOverviewMode = true
            useWideViewPort = true
            userAgentString = tvUserAgent(WebSettings.getDefaultUserAgent(this@WebAppActivity))
        }
        CookieManager.getInstance().setAcceptCookie(true)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                !webNavigationAllowed(request.url.toString())

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (!webNavigationAllowed(url)) view.stopLoading()
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()

            override fun onCloseWindow(window: WebView) = finish()

            override fun onCreateWindow(view: WebView, dialog: Boolean, userGesture: Boolean, resultMsg: Message): Boolean = false

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                fullScreen = view
                (web.parent as ViewGroup).addView(view, MATCH)
            }

            override fun onHideCustomView() {
                fullScreen?.let { (it.parent as? ViewGroup)?.removeView(it) }
                fullScreen = null
            }
        }
    }

    /**
     * Back belongs to the page: YouTube's TV interface closes its own menus on Escape and asks before it
     * exits. Any other page goes back through its history, and leaves when there is none.
     */
    private val back = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            when {
                fullScreen != null -> web.webChromeClient?.onHideCustomView()
                onYouTubeTv() -> pressInPage(KeyEvent.KEYCODE_ESCAPE)
                web.canGoBack() -> web.goBack()
                else -> finish()
            }
        }
    }

    private fun onYouTubeTv(): Boolean {
        val url = web.url?.let(Uri::parse) ?: return false
        return url.host?.endsWith("youtube.com") == true && url.path?.startsWith("/tv") == true
    }

    private fun pressInPage(keyCode: Int) {
        web.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        web.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun readPlayback() {
        web.evaluateJavascript(READ_PLAYBACK) { result ->
            val json = result?.takeIf { it != "null" }?.let(::unquote) ?: return@evaluateJavascript publish(null)
            val state = try {
                JSONObject(json)
            } catch (_: JSONException) {
                null
            }
            publish(state)
        }
    }

    private var artFor: String? = null
    private var art: Bitmap? = null

    private fun thumbnail(videoId: String?): Bitmap? {
        if (videoId != artFor) {
            artFor = videoId
            art = null
            val url = videoId?.let(::youTubeThumbnailUrl) ?: return null
            lifecycleScope.launch {
                val picture = withContext(Dispatchers.IO) { fetchPicture(url) }
                if (artFor == videoId) art = picture
            }
        }
        return art
    }

    private fun fetchPicture(url: String): Bitmap? {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = ART_TIMEOUT_MS
            connection.readTimeout = ART_TIMEOUT_MS
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            connection.inputStream.use { BitmapFactory.decodeStream(it) }
        } catch (_: IOException) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun publish(state: JSONObject?) {
        if (state == null) {
            session.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_NONE, 0, 0f).build())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            return
        }
        val playing = state.optBoolean("playing")
        val positionMs = (state.optDouble("position", 0.0) * 1000).toLong()
        val durationMs = state.optDouble("duration", 0.0).takeIf { it.isFinite() && it > 0 }?.let { (it * 1000).toLong() }
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, state.optString("title").ifBlank { "YouTube" })
                .putString(MediaMetadata.METADATA_KEY_ARTIST, state.optString("artist"))
                .apply { thumbnail(web.url?.let(::youTubeTvVideoId))?.let { putBitmap(MediaMetadata.METADATA_KEY_ART, it) } }
                .apply { durationMs?.let { putLong(MediaMetadata.METADATA_KEY_DURATION, it) } }
                .build(),
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(ACTIONS)
                .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, positionMs, if (playing) 1f else 0f)
                .build(),
        )
        if (playing) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private val controls = object : MediaSession.Callback() {
        override fun onPlay() = run("v.play()")

        override fun onPause() = run("v.pause()")

        override fun onSeekTo(pos: Long) = run("v.currentTime = ${pos / 1000.0}")

        override fun onFastForward() = run("v.currentTime = Math.min(v.duration || 1e9, v.currentTime + 10)")

        override fun onRewind() = run("v.currentTime = Math.max(0, v.currentTime - 10)")

        override fun onSkipToNext() = pressInPage(KeyEvent.KEYCODE_MEDIA_NEXT)

        override fun onSkipToPrevious() = pressInPage(KeyEvent.KEYCODE_MEDIA_PREVIOUS)

        private fun run(action: String) {
            web.evaluateJavascript("(function(){var v=document.querySelector('video');if(v){$action;}})()", null)
            lifecycleScope.launch {
                delay(SETTLE_MS)
                readPlayback()
            }
        }
    }

    private fun unquote(result: String): String? = try {
        org.json.JSONTokener(result).nextValue() as? String
    } catch (_: JSONException) {
        null
    }

    private companion object {
        const val WATCH_MS = 1_000L
        const val SETTLE_MS = 300L
        val MATCH = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        const val ART_TIMEOUT_MS = 6_000
        const val ACTIONS = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS

        /**
         * Reads the page's video and its title. YouTube's TV page shows the title and the channel under it in
         * its title tray; the browser's media controls are the fallback for other pages.
         */
        val READ_PLAYBACK = """
            (function(){
              var v=document.querySelector('video');
              if(!v||!v.src&&!v.currentSrc)return null;
              var m=navigator.mediaSession&&navigator.mediaSession.metadata;
              var title=m&&m.title||'',artist=m&&m.artist||'';
              var tray=document.querySelector('ytlr-video-title-tray');
              if(tray&&tray.textContent.trim()){
                title=tray.textContent.trim();
                var box=tray.parentElement&&tray.parentElement.parentElement;
                var lines=box?[].slice.call(box.querySelectorAll('yt-formatted-string')):[];
                var at=lines.findIndex(function(e){return tray.contains(e);});
                if(at>=0&&lines[at+1])artist=lines[at+1].textContent.trim();
              }
              return JSON.stringify({playing:!v.paused&&!v.ended,position:v.currentTime,duration:v.duration,
                title:title,artist:artist});
            })()
        """.trimIndent()
    }
}
