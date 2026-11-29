package com.emerald.iptv

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Hosts the Emerald IPTV Pro web app (assets/index.html) in a full-screen WebView.
 *
 *  - The page is served from https://appassets.androidplatform.net/ so localStorage
 *    (favourites, last scan, API key) works normally.
 *  - Every outside http/https GET (playlists, .m3u8, .ts segments, logos) goes through
 *    [fetchWithCors], which fetches natively and adds CORS headers. Without this most IPTV
 *    servers would be blocked by the WebView's CORS / mixed-content rules.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var root: FrameLayout
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val assetLoader by lazy {
        WebViewAssetLoader.Builder()
            .setDomain(APP_HOST)
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        webView = WebView(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(webView)
        setContentView(root)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            loadWithOverviewMode = true
            useWideViewPort = true
            cacheMode = WebSettings.LOAD_DEFAULT
        }

        webView.addJavascriptInterface(DeviceBridge(), "AndroidBridge")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView, request: WebResourceRequest
            ): WebResourceResponse? {
                val uri = request.url
                if (uri.host == APP_HOST) return assetLoader.shouldInterceptRequest(uri)
                if (request.method != "GET") return null
                if (uri.scheme != "http" && uri.scheme != "https") return null
                return fetchWithCors(request)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                // keep navigation inside the app page only
                return request.url.host != APP_HOST
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            // Page-initiated fullscreen (the app's Theater button) lands here
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) { callback.onCustomViewHidden(); return }
                customView = view
                customViewCallback = callback
                webView.visibility = View.GONE
                root.addView(
                    view, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }

            override fun onHideCustomView() {
                customView?.let { root.removeView(it) }
                customView = null
                webView.visibility = View.VISIBLE
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
            }

            override fun onConsoleMessage(m: ConsoleMessage): Boolean = true
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customView != null) { // leave system fullscreen first
                    webView.webChromeClient?.onHideCustomView()
                    return
                }
                // Ask the page: close a dialog / leave theater mode / back to Main tab
                webView.evaluateJavascript(
                    "(window.__androidBack ? window.__androidBack() : false)"
                ) { handled ->
                    if (handled != "true") {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        if (savedInstanceState == null) webView.loadUrl("https://$APP_HOST/assets/index.html")
        else webView.restoreState(savedInstanceState)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onResume() { super.onResume(); webView.onResume() }
    override fun onPause() { webView.onPause(); super.onPause() }

    override fun onDestroy() {
        root.removeAllViews()
        webView.destroy()
        super.onDestroy()
    }


    /** Lets the page's swipe gestures control real screen brightness and system media volume. */
    inner class DeviceBridge {
        private val audio get() = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        @JavascriptInterface
        fun setBrightness(v: Float) {
            runOnUiThread {
                val lp = window.attributes
                lp.screenBrightness = v.coerceIn(0.03f, 1f)
                window.attributes = lp
            }
        }

        @JavascriptInterface
        fun getBrightness(): Float {
            val cur = window.attributes.screenBrightness
            if (cur >= 0f) return cur
            return try {
                Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
            } catch (e: Exception) { 0.5f }
        }

        @JavascriptInterface
        fun setVolume(v: Float) {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(v.coerceIn(0f, 1f) * max), 0)
        }

        @JavascriptInterface
        fun getVolume(): Float {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            return audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
        }
    }

    /** Native fetch + permissive CORS headers so hls.js / fetch() can read any stream host. */
    private fun fetchWithCors(request: WebResourceRequest): WebResourceResponse? {
        return try {
            var url = URL(request.url.toString())
            var hops = 0
            var conn = openConn(url, request)
            while (conn.responseCode in REDIRECTS && hops++ < 6) {
                val loc = conn.getHeaderField("Location") ?: break
                url = URL(url, loc)
                conn.disconnect()
                conn = openConn(url, request)
            }

            val code = conn.responseCode
            val stream = (if (code >= 400) conn.errorStream else conn.inputStream)
                ?: ByteArrayInputStream(ByteArray(0))

            val headers = HashMap<String, String>()
            for ((k, v) in conn.headerFields) {
                if (k == null || v == null) continue
                if (k.equals("Transfer-Encoding", true) || k.equals("Content-Length", true) ||
                    k.equals("Content-Encoding", true) || k.startsWith("Access-Control-", true)
                ) continue
                headers[k] = v.joinToString(",")
            }
            headers["Access-Control-Allow-Origin"] = "*"
            headers["Access-Control-Allow-Headers"] = "*"
            headers["Access-Control-Expose-Headers"] = "*"

            val ctype = conn.contentType ?: guessMime(url.path)
            val mime = ctype.substringBefore(';').trim().ifEmpty { "application/octet-stream" }
            val charset = ctype.substringAfter("charset=", "").trim().ifEmpty { null }
            val reason = conn.responseMessage?.takeIf { it.isNotBlank() } ?: "OK"

            WebResourceResponse(mime, charset, code, reason, headers, stream)
        } catch (e: Exception) {
            // let hls.js see a normal network failure and move on
            WebResourceResponse(
                "text/plain", "utf-8", 504, "Gateway Timeout",
                mapOf("Access-Control-Allow-Origin" to "*"),
                ByteArrayInputStream(ByteArray(0))
            )
        }
    }

    private fun openConn(url: URL, request: WebResourceRequest): HttpURLConnection {
        val conn = url.openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 12_000
        conn.readTimeout = 25_000
        for ((k, v) in request.requestHeaders) {
            // Origin/Referer would point at the fake app host; Accept-Encoding is left to
            // HttpURLConnection so gzip is decoded for us.
            if (k.equals("Origin", true) || k.equals("Referer", true) ||
                k.equals("Accept-Encoding", true)
            ) continue
            conn.setRequestProperty(k, v)
        }
        return conn
    }

    private fun guessMime(path: String): String = when {
        path.endsWith(".m3u8", true) || path.endsWith(".m3u", true) -> "application/vnd.apple.mpegurl"
        path.endsWith(".ts", true) -> "video/mp2t"
        path.endsWith(".png", true) -> "image/png"
        path.endsWith(".jpg", true) || path.endsWith(".jpeg", true) -> "image/jpeg"
        else -> "application/octet-stream"
    }

    companion object {
        private const val APP_HOST = "appassets.androidplatform.net"
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
    }
}
