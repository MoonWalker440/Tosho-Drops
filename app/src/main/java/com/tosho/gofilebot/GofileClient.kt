package com.tosho.gofilebot

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

data class GofileFile(val name: String, val link: String, val size: Long)

/**
 * Talks to the public Gofile API using a throw-away guest account:
 *  1. create a guest token
 *  2. list the files behind a gofile.io/d/xxxx page
 *  3. stream a file to disk (the token must be sent as a cookie)
 */
class GofileClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** Lookups give up after 15 s in total, so an unreachable Gofile fails fast. */
    private val api = client.newBuilder().callTimeout(15, TimeUnit.SECONDS).build()

    @Volatile
    private var guestToken: String? = null

    fun token(force: Boolean = false): String {
        val current = guestToken
        if (!force && current != null) return current

        val req = Request.Builder()
            .url("https://api.gofile.io/accounts")
            .header("User-Agent", UA)
            .post("{}".toRequestBody("application/json".toMediaType()))
            .build()
        api.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException(httpError("Gofile account error", resp.code, resp.header("Retry-After"), body))
            val t = JSONObject(body).optJSONObject("data")?.optString("token").orEmpty()
            if (t.isBlank()) throw IOException("Gofile did not return a token")
            guestToken = t
            return t
        }
    }

    /** Lists every file behind one gofile.io/d/xxxx link. */
    fun listFiles(pageUrl: String): List<GofileFile> {
        val id = pageUrl.substringAfter("/d/").substringBefore('?').substringBefore('#').trim('/')
        if (id.isBlank()) throw IOException("Bad Gofile link")

        var last: IOException? = null
        for (attempt in 0..1) {
            try {
                val tok = token(force = attempt > 0)
                val req = Request.Builder()
                    .url("https://api.gofile.io/contents/" + id + "?wt=" + WEBSITE_TOKEN)
                    .header("Authorization", "Bearer " + tok)
                    .header("X-Website-Token", WEBSITE_TOKEN)
                    .header("User-Agent", UA)
                    .build()
                api.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (resp.code == 429) throw RateLimited(httpError("Gofile error", resp.code, resp.header("Retry-After"), body))
                    if (!resp.isSuccessful) throw IOException(httpError("Gofile error", resp.code, resp.header("Retry-After"), body))
                    val json = JSONObject(body)
                    if (json.optString("status") != "ok") {
                        throw IOException("Gofile says: " + json.optString("status"))
                    }
                    val out = ArrayList<GofileFile>()
                    collect(json.getJSONObject("data"), out)
                    return out
                }
            } catch (e: RateLimited) {
                throw e // asking again right away (with a new guest account) only makes it worse
            } catch (e: java.io.InterruptedIOException) {
                throw e // timed out: Gofile is not reachable, a second try would only double the wait
            } catch (e: java.net.ConnectException) {
                throw e
            } catch (e: IOException) {
                last = e
            }
        }
        throw last ?: IOException("Gofile request failed")
    }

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
        val existing = if (dest.exists()) dest.length() else 0L
        val builder = Request.Builder()
            .url(file.link)
            .header("Cookie", "accountToken=" + token)
            .header("User-Agent", UA)
            .header("Referer", "https://gofile.io/")
        if (existing > 0) builder.header("Range", "bytes=" + existing + "-")

        client.newCall(builder.build()).execute().use { resp ->
            if (resp.code == 416) {
                // Nothing left to fetch: the partial file is already complete.
                onBytes(existing)
                return
            }
            if (!resp.isSuccessful) throw IOException("Download failed (" + resp.code + ")")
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

    /** "Gofile error 429 (retry in 60s): {"status":"error-rateLimit"...}" - the server's own words. */
    private fun httpError(what: String, code: Int, retryAfter: String?, body: String): String =
        what + " " + code + (if (retryAfter != null) " (retry in " + retryAfter + "s)" else "") +
            (if (body.isNotBlank()) ": " + body.take(160) else "")

    private class RateLimited(message: String) : IOException(message)

    companion object {
        /** One guest account for the whole app (Feed names and Downloads share it). */
        val shared = GofileClient()

        private const val UA ="Mozilla/5.0 (Android 14; Mobile) ToshoDrops/1.0"

        /**
         * Gofile asks website clients to send this value. It is the one piece of this
         * file that Gofile can rotate; if downloads suddenly start failing with 4xx
         * errors, update it here.
         */
        private const val WEBSITE_TOKEN = "4fd6sg89d7s6"
    }
}
