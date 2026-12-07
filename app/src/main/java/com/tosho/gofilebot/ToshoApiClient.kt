package com.tosho.gofilebot

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ToshoRelease(
    val id: String,
    val title: String,
    val uploader: String,
    val postUrl: String,
    val gofileLinks: List<GoFileItem>,
    val nyaaUrl: String? = null,
    /** Total size in bytes, 0 when unknown. */
    val size: Long = 0L
)

data class GoFileItem(
    val fileName: String,
    val url: String
)

/** Basic info about a post, read from the AnimeTosho JSON feed. */
data class ToshoMeta(
    val id: String,
    val title: String,
    val uploader: String,
    val postUrl: String,
    /** Status reported by the feed (e.g. "complete", "skipped"). May be empty. */
    val status: String,
    val nyaaUrl: String? = null,
    val size: Long = 0L
)

/** One row of the AnimeTosho feed screen. */
data class FeedItem(
    val id: String,
    val title: String,
    val toshoUrl: String,
    val nyaaUrl: String?,
    val timestamp: Long,
    val uploader: String = "",
    /** Total size in bytes, 0 when unknown. */
    val size: Long = 0L
)

class ToshoApiClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val userAgent = "Mozilla/5.0 (Android 14; Mobile) ToshoDrops/1.0"

    fun fetchLatestFeedIds(): List<String> {
        val req = Request.Builder()
            .url("https://feed.animetosho.net/json")
            .header("User-Agent", userAgent)
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string() ?: return emptyList()
            val arr = JSONArray(body)
            val ids = mutableListOf<String>()
            for (i in 0 until minOf(arr.length(), 25)) {
                val obj = arr.getJSONObject(i)
                val id = obj.opt("id")?.toString()
                if (!id.isNullOrBlank()) ids.add(id)
            }
            return ids
        }
    }

    /**
     * Ids of everything new since the last scan: reads feed pages (newest first) until a page
     * contains an id we already handled, or [maxPages] pages were read.
     */
    fun fetchNewFeedIds(handled: Set<String>, maxPages: Int): List<String> {
        val out = LinkedHashSet<String>()
        for (page in 1..maxPages) {
            val pageItems = fetchFeedPage(page) ?: break
            if (pageItems.isEmpty()) break
            var reached = false
            for (entry in pageItems) {
                out.add(entry.id)
                if (handled.contains(entry.id)) reached = true
            }
            if (reached) break
        }
        return out.toList()
    }

    /** One page of the newest uploads (page 1 = newest). Returns null if every host failed. */
    fun fetchFeedPage(page: Int, query: String = ""): List<FeedItem>? {
        for (host in listOf("https://feed.animetosho.net", "https://feed.animetosho.org")) {
            try {
                val req = Request.Builder()
                    .url(host + "/json?page=" + page +
                        (if (query.isBlank()) "" else "&q=" + java.net.URLEncoder.encode(query, "UTF-8")))
                    .header("User-Agent", userAgent)
                    .build()
                val parsed = client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null else parseFeed(resp.body?.string())
                }
                if (parsed != null) return parsed
            } catch (e: Exception) {
                // try the next host
            }
        }
        return null
    }

    private fun nyaaOf(obj: JSONObject): String? {
        val rawNyaa = obj.opt("nyaa_id")
        val nyaaId = if (rawNyaa == null || rawNyaa == JSONObject.NULL) "" else rawNyaa.toString()
        val website = obj.optString("website_url", "")
        return when {
            nyaaId.isNotBlank() && nyaaId != "0" -> "https://nyaa.si/view/" + nyaaId
            website.contains("nyaa", ignoreCase = true) -> website
            else -> null
        }
    }

    private fun parseFeed(body: String?): List<FeedItem>? {
        if (body.isNullOrBlank()) return null
        val arr = JSONArray(body)
        val out = ArrayList<FeedItem>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.opt("id")?.toString().orEmpty()
            if (id.isBlank()) continue
            val title = obj.optString("title", "").ifBlank { "Untitled #" + id }
            val link = obj.optString("link", "").ifBlank { "https://animetosho.net/view/" + id }
                .replace("animetosho.org", "animetosho.net")

            val nyaaUrl = nyaaOf(obj)
            val group = Regex("""^\[([^\]]+)\]""").find(title.trim())?.groupValues?.get(1)?.trim()
            val submitter = obj.optJSONObject("nyaa_info")?.optString("submitter", "")?.trim().orEmpty()
            val uploader = group
                ?: submitter.takeIf { it.isNotBlank() && it != "Anonymous" }
                ?: ""
            out.add(FeedItem(id, title, link, nyaaUrl, obj.optLong("timestamp", 0L), uploader, obj.optLong("total_size", 0L)))
        }
        return out
    }

    /** Title, uploader, post link and status of one post. Returns null if it could not be read. */
    fun fetchMeta(id: String): ToshoMeta? {
        val req = Request.Builder()
            .url("https://feed.animetosho.net/json?show=torrent&id=" + id)
            .header("User-Agent", userAgent)
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string() ?: return null
            val json = JSONObject(body)

            val title = json.optString("title", "Unknown Release")
            val link = json.optString("link", "https://animetosho.net/view/" + id)
                .replace("animetosho.org", "animetosho.net")

            return ToshoMeta(
                id = id,
                title = title,
                uploader = extractUploader(title, json),
                postUrl = link,
                status = json.optString("status", ""),
                nyaaUrl = nyaaOf(json),
                size = json.optLong("total_size", 0L)
            )
        }
    }

    /**
     * Opens the post page and reads ONLY the GoFile links from its "Download" box.
     * Returns null when the page could not be loaded (try again next scan).
     */
    fun fetchPage(postUrl: String): PageResult? {
        val candidates = linkedSetOf(
            postUrl,
            postUrl.replace("animetosho.net", "animetosho.org"),
            postUrl.replace("animetosho.org", "animetosho.net")
        )
        for (url in candidates) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", userAgent)
                    .header("Accept", "text/html")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val html = resp.body?.string()
                        if (!html.isNullOrBlank()) return ToshoPageParser.parse(html)
                    }
                }
            } catch (e: Exception) {
                // try the next address
            }
        }
        return null
    }

    private fun extractUploader(title: String, json: JSONObject): String {
        val nyaaInfo = json.optJSONObject("nyaa_info")
        val submitter = nyaaInfo?.optString("submitter", "") ?: ""
        if (submitter.isNotBlank() && submitter != "Anonymous") {
            return submitter.trim()
        }
        val bracketRegex = Regex("""^\[([^\]]+)\]""")
        val bracketMatch = bracketRegex.find(title.trim())
        return bracketMatch?.groupValues?.get(1)?.trim() ?: "Unknown"
    }
}
