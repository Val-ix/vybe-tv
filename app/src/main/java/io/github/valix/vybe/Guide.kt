package io.github.valix.vybe

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout

/** The guide (assets/guide.html, made from docs/GUIDE.md). Up and Down scroll on a remote, swipe on a phone, Back closes. */
class GuideActivity : Activity() {
    private lateinit var web: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this).apply {
            settings.javaScriptEnabled = false
            setBackgroundColor(Color.rgb(0x11, 0x13, 0x16))
            isFocusable = true
            // Links stay put: a TV has nowhere to open them
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            }
            loadUrl("file:///android_asset/guide.html")
        }
        setContentView(FrameLayout(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(Color.rgb(0x11, 0x13, 0x16))
            addView(web)
        })
        web.requestFocus()
        // The app theme is full screen; on an upright phone show the status bar (light icons on the dark page), like Vybe's own screens
        val upright = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        if (upright) {
            @Suppress("DEPRECATION") window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
            if (android.os.Build.VERSION.SDK_INT >= 30) window.insetsController?.let { ic ->
                ic.show(android.view.WindowInsets.Type.statusBars())
                ic.setSystemBarsAppearance(0, android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)
            }
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { web.pageDown(false); return true }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_MEDIA_REWIND -> { web.pageUp(false); return true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> return true
        }
        return super.dispatchKeyEvent(e)
    }
}
