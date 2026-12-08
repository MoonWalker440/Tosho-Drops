package com.tosho.gofilebot

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

data class GofileFile(val name: String, val link: String, val size: Long)

/**
 * Gofile access the way the gofile-enhanced userscript does it: Gofile's own website code does
 * the API work, the app only reads the result.
 *  1. A hidden WebView opens gofile.io/d/xxxx; the site creates its guest account and sets the
 *     accountToken cookie.
 *  2. Folder contents come from the site's own getFolder() (js/services/contents.js), so the
 *     website token Gofile rotates is always the current one.
 *  3. Files are streamed with OkHttp using that cookie and the WebView's own User-Agent.
 */
class GofileClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private var app: Context? = null
    /** One page at a time: every listing runs in the same Gofile tab. */
    private val site = Mutex()
    /** Main thread only. */
    private var web: WebView? = null
    @Volatile
    private var userAgent: String? = null
    /** After Gofile refuses (rate limit / block), no Gofile request at all until this time. */
    @Volatile
    private var quietUntil = 0L

    fun init(context: Context) {
        app = context.applicationContext
    }

    /** The guest account Gofile's page created (sent as a cookie when downloading). */
    fun token(): String = cookieToken() ?: throw IOException("Gofile has not opened a session yet")

    /** Headers that let a player stream a Gofile link (same ones the downloader sends). */
    fun streamHeaders(): Map<String, String> = mapOf(
        "Cookie" to "accountToken=" + token(),
        "User-Agent" to (userAgent ?: throw IOException("Gofile has not opened a session yet")),
        "Referer" to "https://gofile.io/"
    )

    /** Lists every file behind one gofile.io/d/xxxx link, using Gofile's own page code. */
    suspend fun listFiles(pageUrl: String): List<GofileFile> {
        val id = pageUrl.substringAfter("/d/").substringBefore('?').substringBefore('#').trim('/')
        if (id.isBlank()) throw IOException("Bad Gofile link")
        checkNotQuiet()

        val raw = site.withLock {
            // withTimeoutOrNull: a timeout must surface as an error, not as a silent cancellation.
            withTimeoutOrNull(PAGE_TIMEOUT_MS) { withContext(Dispatchers.Main) { fetchFolder(id) } }
        } ?: throw IOException("Gofile did not answer in " + PAGE_TIMEOUT_MS / 1000 + " s")

        val json = JSONObject(raw)
        val status = json.optString("status", "ok")
        if (status == "error-rateLimit") refused("Gofile says: error-rateLimit")
        if (status != "ok") {
            throw IOException("Gofile says: " + status + json.optString("message").let { if (it.isNotBlank()) " (" + it + ")" else "" })
        }
        val data = json.optJSONObject("data") ?: throw IOException("Gofile sent no folder data")
        val out = ArrayList<GofileFile>()
        collect(data, out)
        return out
    }

    /** Main thread. Opens Gofile once, then asks its own getFolder() for [id]. */
    private suspend fun fetchFolder(id: String): String {
        val w = web ?: openSite(id)
        val token = awaitToken()
        val key = "__toshoFolder" + System.nanoTime()
        w.evaluateJavascript(
            "(function(){import('/js/services/contents.js')" +
                ".then(function(m){return m.getFolder(" + JSONObject.quote(token) + "," + JSONObject.quote(id) + ",{});})" +
                ".then(function(r){window." + key + "=JSON.stringify(r);})" +
                ".catch(function(e){window." + key + "=JSON.stringify({status:'error-page',message:String(e)});});})();",
            null
        )
        while (true) {
            delay(200)
            val v = eval(w, "window." + key + "===undefined?null:window." + key)
            if (v != "null") {
                eval(w, "delete window." + key)
                return JSONArray("[" + v + "]").getString(0)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openSite(id: String): WebView {
        val context = app ?: throw IllegalStateException("GofileClient.init() was not called")
        val w = WebView(context)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.webViewClient = WebViewClient()
        userAgent = w.settings.userAgentString
        w.loadUrl("https://gofile.io/d/" + id)
        web = w
        return w
    }

    /** Waits until Gofile's page has set its guest account cookie. */
    private suspend fun awaitToken(): String {
        while (true) {
            cookieToken()?.let { return it }
            delay(250)
        }
    }

    private fun cookieToken(): String? =
        CookieManager.getInstance().getCookie("https://gofile.io")
            ?.split(';')
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("accountToken=") }
            ?.substringAfter('=')
            ?.takeIf { it.isNotBlank() }

    private suspend fun eval(w: WebView, js: String): String =
        suspendCancellableCoroutine { cont -> w.evaluateJavascript(js) { cont.resume(it ?: "null") } }

    private fun collect(node: JSONObject, out: MutableList<GofileFile>) {
        if (node.optString("type") == "file") {
            val link = node.optString("link", "")
            if (link.isNotBlank()) {
                out.add(GofileFile(node.optString("name", "file"), link, node.optLong("size", 0L)))
            }
            return
        }
        val children = node.optJSONObject("children") ?: return
        val keys = children.keys()
        while (keys.hasNext()) {
            val child = children.optJSONObject(keys.next()) ?: continue
            collect(child, out)
        }
    }

    /**
     * Streams [file] into [dest]. If [dest] already holds a partial download, the
     * transfer resumes from where it stopped. [onBytes] gets the running total.
     */
    fun download(file: GofileFile, dest: File, token: String, onBytes: (Long) -> Unit) {
        checkNotQuiet()
        val existing = if (dest.exists()) dest.length() else 0L
        val builder = Request.Builder()
            .url(file.link)
            .header("Cookie", "accountToken=" + token)
            .header("User-Agent", userAgent ?: throw IOException("Gofile has not opened a session yet"))
            .header("Referer", "https://gofile.io/")
        if (existing > 0) builder.header("Range", "bytes=" + existing + "-")

        client.newCall(builder.build()).execute().use { resp ->
            if (resp.code == 416) {
                // Nothing left to fetch: the partial file is already complete.
                onBytes(existing)
                return
            }
            if (resp.code == 403 || resp.code == 429) refused("Gofile refused the download (HTTP " + resp.code + ")")
            if (!resp.isSuccessful) throw Refused("Download failed (HTTP " + resp.code + ")")
            val body = resp.body ?: throw IOException("Empty download")
            val resumed = resp.code == 206
            var total = if (resumed) existing else 0L

            body.byteStream().use { input ->
                FileOutputStream(dest, resumed).use { output ->
                    val buf = ByteArray(64 * 1024)
                    var lastTick = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        total += n
                        val now = System.currentTimeMillis()
                        if (now - lastTick > 250) {
                            lastTick = now
                            onBytes(total)
                        }
                    }
                    onBytes(total)
                }
            }
        }
    }

    private fun checkNotQuiet() {
        val wait = quietUntil - System.currentTimeMillis()
        if (wait > 0) {
            throw Refused("Gofile asked us to slow down. Try again in " + (wait / 60_000 + 1) + " min")
        }
    }

    /** Gofile said stop: go quiet for [QUIET_MS] so the app never keeps knocking. */
    private fun refused(message: String): Nothing {
        quietUntil = System.currentTimeMillis() + QUIET_MS
        throw Refused(message + ". Pausing Gofile for " + QUIET_MS / 60_000 + " min")
    }

    /** The server answered and said no: retrying would only repeat the same request. */
    class Refused(message: String) : IOException(message)

    companion object {
        /** One Gofile session for the whole app (Feed names and Downloads share it). */
        val shared = GofileClient()

        private const val PAGE_TIMEOUT_MS = 30_000L
        private const val QUIET_MS = 15 * 60_000L
    }
}
