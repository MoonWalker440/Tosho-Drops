package com.tosho.gofilebot

import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Plays [video] in a site's own player page (Dailymotion) with that player's own controls and ads.
 * Its fullscreen button turns the phone sideways. Back leaves fullscreen first, then closes.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PagePlayerScreen(video: EmbedVideo, onClose: () -> Unit) {
    val context = LocalContext.current
    val activity = context as Activity

    val root = remember { FrameLayout(context) }
    val chrome = remember {
        object : WebChromeClient() {
            var shown: View? = null
            var callback: CustomViewCallback? = null

            override fun onShowCustomView(view: View, cb: CustomViewCallback) {
                root.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                shown = view
                callback = cb
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }

            // Called by the page when it leaves fullscreen, and by Back. Safe to call twice.
            override fun onHideCustomView() {
                val view = shown ?: return
                shown = null
                root.removeView(view)
                callback?.onCustomViewHidden()
                callback = null
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
    val webView = remember {
        WebView(context).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            webViewClient = WebViewClient()
            webChromeClient = chrome
            root.addView(this, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            loadUrl(video.url)
        }
    }

    BackHandler {
        if (chrome.shown != null) chrome.onHideCustomView() else onClose()
    }

    DisposableEffect(Unit) {
        val window = activity.window
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val bars = WindowInsetsControllerCompat(window, window.decorView)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            webView.destroy()
            bars.show(WindowInsetsCompat.Type.systemBars())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    AndroidView(factory = { root }, modifier = Modifier.fillMaxSize().background(Color.Black))
}
