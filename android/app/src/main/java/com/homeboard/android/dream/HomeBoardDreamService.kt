package com.homeboard.android.dream

import android.annotation.SuppressLint
import android.service.dreams.DreamService
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.homeboard.android.service.HomeBoardServerService
import com.homeboard.android.service.ServerPreferences

/**
 * Android TV / Tablet Screen Saver (Daydream) that displays the local
 * HomeBoard Wall Dashboard instead of the default idle slideshow.
 *
 * Pair the in-app Wall Dashboard once with a read-only display session; this
 * DreamService shares the same WebView cookie store.
 */
class HomeBoardDreamService : DreamService() {

    private var webView: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = true

        val prefs = ServerPreferences(this)
        val port = prefs.getPort()

        // Ensure the embedded server is running when the screensaver activates.
        if (!HomeBoardServerService.state.value.isRunning) {
            runCatching { HomeBoardServerService.start(this, port) }
        }

        CookieManager.getInstance().setAcceptCookie(true)

        val view = WebView(this).apply {
            setBackgroundColor(0xFF0F172A.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            webViewClient = WebViewClient()
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            loadUrl("http://127.0.0.1:$port/")
        }
        webView = view
        setContentView(view)
    }

    override fun onDetachedFromWindow() {
        webView?.let {
            it.stopLoading()
            it.destroy()
        }
        webView = null
        super.onDetachedFromWindow()
    }
}
