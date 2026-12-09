package com.tosho.gofilebot

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * Loads a page in a hidden browser (WebView) and hands back its HTML once it is ready.
 * A real browser engine passes the "are you a bot" checks (JavaScript proof-of-work pages) that
 * block plain HTTP requests, which is how Nitter mirrors keep scripts out.
 */
object NewsWeb {
    private val main = Handler(Looper.getMainLooper())

    private fun decode(raw: String?): String? {
        if (raw == null || raw == "null") return null
        return try { JSONTokener(raw).nextValue() as? String } catch (e: Exception) { null }
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun html(
        context: Context,
        url: String,
        done: (String) -> Boolean,
        failed: (String) -> Boolean,
        timeoutMs: Long = 25000L
    ): String? = suspendCancellableCoroutine { cont ->
        main.post {
            val wv = try { WebView(context.applicationContext) } catch (e: Exception) {
                if (cont.isActive) cont.resume(null)
                return@post
            }
            var finished = false
            fun finish(result: String?) {
                if (finished) return
                finished = true
                try { wv.stopLoading(); wv.destroy() } catch (e: Exception) { }
                if (cont.isActive) cont.resume(result)
            }
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true
            wv.webViewClient = WebViewClient()
            wv.layout(0, 0, 1080, 1920)
            val start = SystemClock.uptimeMillis()
            val poll = object : Runnable {
                override fun run() {
                    if (finished) return
                    wv.evaluateJavascript("document.documentElement.outerHTML") { raw ->
                        if (finished) return@evaluateJavascript
                        val h = decode(raw)
                        when {
                            h != null && done(h) -> finish(h)
                            h != null && failed(h) -> finish(null)
                            SystemClock.uptimeMillis() - start > timeoutMs -> finish(null)
                            else -> main.postDelayed(this, 800)
                        }
                    }
                }
            }
            cont.invokeOnCancellation { main.post { finish(null) } }
            wv.loadUrl(url)
            main.postDelayed(poll, 1500)
        }
    }
}
