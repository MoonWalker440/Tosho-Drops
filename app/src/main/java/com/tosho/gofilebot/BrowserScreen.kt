package com.tosho.gofilebot

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

/** App-wide switch for the in-app browser: set [url] to open it, null to close it. */
object InAppBrowser {
    var url by mutableStateOf<String?>(null)
        private set

    fun open(target: String) { url = target }
    fun close() { url = null }
}

private fun normalize(input: String): String {
    val t = input.trim()
    return when {
        t.isEmpty() -> "https://www.google.com"
        t.startsWith("http://") || t.startsWith("https://") -> t
        t.contains(' ') || !t.contains('.') -> "https://www.google.com/search?q=" + Uri.encode(t)
        else -> "https://$t"
    }
}

/**
 * A full-screen browser. Files the page offers for download are saved by the app's downloader
 * (to the folder chosen in Settings), with the page's own cookies so logins keep working.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(startUrl: String, onClose: () -> Unit, onPlay: (String) -> Unit) {
    val context = LocalContext.current
    var address by remember { mutableStateOf(startUrl) }
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    val web = remember { mutableStateOf<WebView?>(null) }

    val active by DownloadCenter.active.collectAsState()
    val videos by DownloadCenter.videos.collectAsState()
    val webKey = active.keys.firstOrNull { it.startsWith("web:") }
    val webState = webKey?.let { active[it] }
    val lastSaved = videos.firstOrNull { it.releaseId.startsWith("web:") }

    BackHandler {
        val w = web.value
        if (w != null && w.canGoBack()) w.goBack() else onClose()
    }

    DisposableEffect(Unit) {
        onDispose {
            web.value?.let {
                it.stopLoading()
                (it.parent as? ViewGroup)?.removeView(it)
                it.destroy()
            }
            web.value = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                val w = web.value
                if (w != null && w.canGoBack()) w.goBack() else onClose()
            }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            TextField(
                value = address,
                onValueChange = { address = it },
                singleLine = true,
                modifier = Modifier.weight(1f),
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { web.value?.loadUrl(normalize(address)) }),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent
                )
            )
            IconButton(onClick = { web.value?.reload() }) { Icon(Icons.Rounded.Refresh, "Reload") }
            IconButton(onClick = {
                try {
                    val u = web.value?.url ?: address
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                }
            }) { Icon(Icons.Rounded.OpenInNew, "Open in your browser") }
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close") }
        }
        if (progress in 1..99) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().height(3.dp))
        } else {
            Box(Modifier.fillMaxWidth().height(3.dp))
        }

        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    settings.setSupportZoom(true)
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.mediaPlaybackRequiresUserGesture = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val u = request.url
                            val scheme = u.scheme ?: return false
                            if (scheme == "http" || scheme == "https") return false
                            // Other schemes (intent:, market: ...) go to the phone, not into the page.
                            try {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            } catch (e: Exception) {
                            }
                            return true
                        }

                        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                            address = url
                            canGoBack = view.canGoBack()
                        }

                        override fun onPageFinished(view: WebView, url: String) {
                            address = url
                            canGoBack = view.canGoBack()
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView, newProgress: Int) {
                            progress = newProgress
                        }
                    }
                    setDownloadListener { url, userAgent, _, mime, _ ->
                        if (url.startsWith("blob:") || url.startsWith("data:")) {
                            Toast.makeText(ctx, "This site hands the file over in a way the app can't save. Use \"Open in your browser\".", Toast.LENGTH_LONG).show()
                        } else {
                            val cookie = CookieManager.getInstance().getCookie(url) ?: ""
                            val name = URLUtil.guessFileName(url, null, mime)
                            DownloadCenter.startWeb(url, userAgent ?: settings.userAgentString, cookie, this.url ?: "", name, mime ?: "")
                            Toast.makeText(ctx, "Downloading $name", Toast.LENGTH_SHORT).show()
                        }
                    }
                    web.value = this
                    loadUrl(normalize(startUrl))
                }
            }
        )

        if (webKey != null || lastSaved != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (webKey != null) {
                    val p = (webState as? DlState.Running)?.progress
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (p == null) "Preparing download..." else "Downloading " + (p * 100).toInt() + "%",
                            fontSize = 13.sp
                        )
                        if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                } else if (lastSaved != null) {
                    Text("Saved: " + lastSaved.name, fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f))
                    if (lastSaved.isVideo) {
                        TextButton(onClick = { onPlay(lastSaved.path) }) { Text("Play") }
                    }
                }
            }
        }
    }
}
