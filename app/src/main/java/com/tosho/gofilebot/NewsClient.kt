package com.tosho.gofilebot

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/** One post from an X (Twitter) account: its text, pictures and video. */
data class NewsPost(
    val id: String,
    val handle: String,
    val name: String,
    val avatar: String,
    val text: String,
    val time: Long,
    val images: List<String>,
    val videoUrl: String?,
    val videoPoster: String?,
    val url: String
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("handle", handle).put("name", name).put("avatar", avatar)
        .put("text", text).put("time", time).put("images", JSONArray(images))
        .put("video", videoUrl ?: "").put("poster", videoPoster ?: "").put("url", url)

    companion object {
        fun fromJson(o: JSONObject): NewsPost {
            val imgs = ArrayList<String>()
            val arr = o.optJSONArray("images")
            if (arr != null) for (i in 0 until arr.length()) imgs.add(arr.optString(i))
            return NewsPost(
                o.optString("id"), o.optString("handle"), o.optString("name"), o.optString("avatar"),
                o.optString("text"), o.optLong("time"), imgs,
                o.optString("video").ifBlank { null }, o.optString("poster").ifBlank { null }, o.optString("url")
            )
        }
    }
}

/**
 * The Anime News tab's data. X has no free feed, so posts are read two ways: first X's own
 * public embed timeline, then, if that gives nothing, the RSS feed of a Nitter mirror
 * (a free X front end). Sources are kept in SharedPreferences.
 */
object NewsStore {
    val DEFAULT_INSTANCES = listOf(
        "https://nitter.poast.org",
        "https://nitter.privacyredirect.com",
        "https://nitter.tiekoetter.com",
        "https://nuku.trabun.org",
        "https://nitter.catsarch.com",
        "https://nitter.ip6arpa.uk"
    )

    val posts = mutableStateListOf<NewsPost>()
    val handles = mutableStateListOf<String>()
    val extraInstances = mutableStateListOf<String>()
    var loading by mutableStateOf(false)
    var status by mutableStateOf("")
    var lastLoaded by mutableStateOf(0L)
    private var ready = false

    private fun prefs(c: Context) = c.getSharedPreferences("tosho_news", Context.MODE_PRIVATE)

    fun init(c: Context) {
        if (ready) return
        ready = true
        val p = prefs(c)
        val saved = p.getString("handles", null)
        handles.clear()
        handles.addAll((saved ?: "animetv_jp").split(',').map { it.trim() }.filter { it.isNotEmpty() })
        extraInstances.clear()
        extraInstances.addAll((p.getString("instances", "") ?: "").split('\n').map { it.trim() }.filter { it.isNotEmpty() })
        try {
            val arr = JSONArray(p.getString("cache", "[]"))
            val list = ArrayList<NewsPost>()
            for (i in 0 until arr.length()) list.add(NewsPost.fromJson(arr.getJSONObject(i)))
            posts.clear()
            posts.addAll(list)
        } catch (e: Exception) {
        }
        lastLoaded = p.getLong("loaded", 0L)
    }

    private fun saveSources(c: Context) {
        prefs(c).edit()
            .putString("handles", handles.joinToString(","))
            .putString("instances", extraInstances.joinToString("\n"))
            .apply()
    }

    /** Accepts "animetv_jp", "@animetv_jp" or a full x.com / twitter.com link. */
    fun normalizeHandle(raw: String): String {
        var s = raw.trim()
        s = s.substringAfter("twitter.com/", s).substringAfter("x.com/", s)
        s = s.trimStart('@').substringBefore('?').substringBefore('/').trim()
        return s.filter { it.isLetterOrDigit() || it == '_' }
    }

    fun addHandle(c: Context, raw: String): Boolean {
        val h = normalizeHandle(raw)
        if (h.isEmpty() || handles.any { it.equals(h, true) }) return false
        handles.add(h)
        saveSources(c)
        return true
    }

    fun removeHandle(c: Context, h: String) {
        handles.remove(h)
        posts.removeAll { it.handle.equals(h, true) }
        saveSources(c)
    }

    fun addInstance(c: Context, raw: String): Boolean {
        var u = raw.trim().trimEnd('/')
        if (u.isEmpty()) return false
        if (!u.startsWith("http")) u = "https://$u"
        if (extraInstances.contains(u)) return false
        extraInstances.add(u)
        saveSources(c)
        return true
    }

    fun removeInstance(c: Context, u: String) {
        extraInstances.remove(u)
        saveSources(c)
    }

    suspend fun refresh(c: Context) {
        if (loading) return
        loading = true
        status = ""
        try {
            val names = handles.toList()
            val instances = (extraInstances + DEFAULT_INSTANCES).distinct()
            val failed = ArrayList<String>()
            val all = coroutineScope {
                names.map { h ->
                    async {
                        val r = NewsClient.load(c.applicationContext, h, instances)
                        if (r.isEmpty()) failed.add(h)
                        r
                    }
                }.awaitAll()
            }.flatten()
            if (all.isNotEmpty()) {
                val merged = (all + posts.filter { old -> all.none { it.id == old.id } && names.any { it.equals(old.handle, true) } })
                    .distinctBy { it.id }
                    .sortedByDescending { it.time }
                    .take(150)
                posts.clear()
                posts.addAll(merged)
                lastLoaded = System.currentTimeMillis()
                val arr = JSONArray()
                merged.forEach { arr.put(it.toJson()) }
                prefs(c).edit().putString("cache", arr.toString()).putLong("loaded", lastLoaded).apply()
            }
            status = when {
                names.isEmpty() -> "Add an X account with the + button."
                all.isEmpty() -> "Couldn't load posts. X and the free mirrors are blocking requests right now. " +
                    "Open Sources and add a Nitter mirror that works for you, then refresh."
                failed.isNotEmpty() -> "No posts found for: " + failed.joinToString { "@$it" }
                else -> ""
            }
        } finally {
            loading = false
        }
    }
}

object NewsClient {
    private const val UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private suspend fun get(url: String, accept: String): String? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(url).header("User-Agent", UA).header("Accept", accept).build()
            http.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        } catch (e: Exception) {
            null
        }
    }

    /** One hidden browser at a time. */
    private val webLock = Mutex()

    suspend fun load(context: Context, handle: String, instances: List<String>): List<NewsPost> {
        // The Nitter timeline is the real, newest-first list. X's embed timeline is only a cached,
        // ranked sample (often weeks old), so it is the last resort.
        // 1. fast: RSS from mirrors with plain requests
        for (inst in instances.take(3)) {
            val xml = get("$inst/$handle/rss", "application/rss+xml,text/xml,*/*") ?: continue
            if (!xml.contains("<rss") && !xml.contains("<feed")) continue
            val r = try { parseRss(xml, handle, inst) } catch (e: Exception) { emptyList() }
            if (r.isNotEmpty()) return r
        }
        // 2. a hidden browser, which passes the bot checks that stop plain requests
        val viaMirror = webLock.withLock {
            for (inst in instances.take(5)) {
                val page = NewsWeb.html(
                    context, "$inst/$handle",
                    done = { it.contains("timeline-item") },
                    failed = { it.contains("error-panel") || it.contains("Instance has been rate limited") },
                    timeoutMs = 25000L
                ) ?: continue
                val r = try { parseNitterHtml(page, handle, inst) } catch (e: Exception) { emptyList() }
                if (r.isNotEmpty()) return@withLock r
            }
            emptyList<NewsPost>()
        }
        if (viaMirror.isNotEmpty()) return viaMirror
        // 3. last resort: X's embed timeline
        val syn = get("https://syndication.twitter.com/srv/timeline-profile/screen-name/$handle?showReplies=false", "text/html")
        if (syn != null) {
            val r = try { parseSyndication(syn, handle) } catch (e: Exception) { emptyList() }
            if (r.isNotEmpty()) return r
        }
        return webLock.withLock {
            val synWeb = NewsWeb.html(
                context, "https://syndication.twitter.com/srv/timeline-profile/screen-name/$handle?showReplies=false",
                done = { it.contains("__NEXT_DATA__") && it.contains("\"entries\"") },
                failed = { it.contains("Rate limit exceeded") },
                timeoutMs = 15000L
            )
            if (synWeb != null) try { parseSyndication(synWeb, handle) } catch (e: Exception) { emptyList() } else emptyList()
        }
    }

    // ---------------------------------------------------------------- X embed timeline

    private val twDate = SimpleDateFormat("EEE MMM dd HH:mm:ss Z yyyy", Locale.ENGLISH)

    internal fun parseSyndication(html: String, handle: String): List<NewsPost> {
        val m = Regex("<script id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>", RegexOption.DOT_MATCHES_ALL).find(html)
            ?: return emptyList()
        val root = JSONObject(m.groupValues[1])
        val entries = root.optJSONObject("props")?.optJSONObject("pageProps")
            ?.optJSONObject("timeline")?.optJSONArray("entries") ?: return emptyList()
        val out = ArrayList<NewsPost>()
        for (i in 0 until entries.length()) {
            val e = entries.optJSONObject(i) ?: continue
            if (e.optString("type", "tweet") != "tweet") continue
            val content = e.optJSONObject("content") ?: continue
            val t = content.optJSONObject("tweet") ?: content
            val p = tweetToPost(t, handle) ?: continue
            out.add(p)
        }
        return out
    }

    private fun tweetToPost(t0: JSONObject, handle: String): NewsPost? {
        // A repost shows the original post.
        val t = t0.optJSONObject("retweeted_status") ?: t0
        val id = t.optString("id_str").ifBlank { t.optString("id") }
        if (id.isBlank()) return null
        val user = t.optJSONObject("user")
        val screen = user?.optString("screen_name").orEmpty().ifBlank { handle }
        var text = t.optString("full_text").ifBlank { t.optString("text") }
        val entities = t.optJSONObject("entities")
        val urls = entities?.optJSONArray("urls")
        if (urls != null) for (k in 0 until urls.length()) {
            val u = urls.optJSONObject(k) ?: continue
            val short = u.optString("url")
            if (short.isNotBlank()) text = text.replace(short, u.optString("expanded_url").ifBlank { short })
        }
        val media = (t.optJSONObject("extended_entities") ?: entities)?.optJSONArray("media")
        val images = ArrayList<String>()
        var video: String? = null
        var poster: String? = null
        if (media != null) for (k in 0 until media.length()) {
            val md = media.optJSONObject(k) ?: continue
            text = text.replace(md.optString("url"), "")
            val pic = md.optString("media_url_https")
            when (md.optString("type")) {
                "video", "animated_gif" -> {
                    if (video == null) {
                        val variants = md.optJSONObject("video_info")?.optJSONArray("variants")
                        var best: String? = null
                        var bestRate = -1
                        if (variants != null) for (v in 0 until variants.length()) {
                            val vo = variants.optJSONObject(v) ?: continue
                            if (vo.optString("content_type") != "video/mp4") continue
                            val rate = vo.optInt("bitrate", 0)
                            // best quality that is still sensible on a phone
                            val score = if (rate in 1..2_500_000) rate else if (rate == 0) 0 else 1
                            if (score > bestRate) { bestRate = score; best = vo.optString("url") }
                        }
                        video = best
                        poster = pic
                    }
                }
                else -> if (pic.isNotBlank()) images.add(pic + (if (pic.contains('?')) "" else "?name=large"))
            }
        }
        text = unescape(text).trim()
        val time = try { twDate.parse(t.optString("created_at"))?.time ?: snowflake(id) } catch (e: Exception) { snowflake(id) }
        val avatar = user?.optString("profile_image_url_https").orEmpty().replace("_normal", "_bigger")
        return NewsPost(
            id = id, handle = screen, name = user?.optString("name").orEmpty().ifBlank { screen },
            avatar = avatar, text = text, time = time, images = images,
            videoUrl = video, videoPoster = poster, url = "https://x.com/$screen/status/$id"
        )
    }

    private fun snowflake(id: String): Long = try { (id.toLong() shr 22) + 1288834974657L } catch (e: Exception) { 0L }

    // ---------------------------------------------------------------- Nitter RSS

    internal fun parseRss(xml: String, handle: String, instance: String): List<NewsPost> {
        val out = ArrayList<NewsPost>()
        val pubFmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.ENGLISH).apply { timeZone = TimeZone.getTimeZone("GMT") }
        val feedTitle = tag(xml.substringBefore("<item"), "title").orEmpty()
        val displayName = feedTitle.substringBefore(" / @").ifBlank { handle }
        val avatar = Regex("<url>(.*?)</url>").find(xml.substringBefore("<item"))?.groupValues?.get(1).orEmpty()
        for (item in Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(xml)) {
            val body = item.groupValues[1]
            val link = tag(body, "link").orEmpty()
            val id = Regex("status/(\\d+)").find(link)?.groupValues?.get(1)
                ?: tag(body, "guid")?.let { Regex("(\\d{6,})").find(it)?.groupValues?.get(1) } ?: continue
            val creator = tag(body, "dc:creator").orEmpty().trimStart('@')
            val html = tag(body, "description").orEmpty()
            val images = ArrayList<String>()
            for (m in Regex("<img[^>]+src=\"([^\"]+)\"").findAll(html)) images.add(unproxy(m.groupValues[1], instance))
            var video: String? = null
            var poster: String? = null
            val vm = Regex("<video[^>]*?(?:poster=\"([^\"]*)\")?[^>]*>(.*?)</video>", RegexOption.DOT_MATCHES_ALL).find(html)
            if (vm != null) {
                poster = vm.groupValues[1].takeIf { it.isNotBlank() }?.let { unproxy(it, instance) }
                video = Regex("src=\"([^\"]+)\"").find(vm.value)?.groupValues?.get(1)?.let { unproxy(it, instance) }
                if (poster != null) images.remove(poster)
            }
            val text = unescape(
                html.replace(Regex("<video.*?</video>", RegexOption.DOT_MATCHES_ALL), "")
                    .replace(Regex("<img[^>]*>"), "")
                    .replace(Regex("<br\\s*/?>"), "\n")
                    .replace(Regex("</p>"), "\n")
                    .replace(Regex("<[^>]+>"), "")
            ).trim()
            val time = try { pubFmt.parse(tag(body, "pubDate").orEmpty())?.time ?: snowflake(id) } catch (e: Exception) { snowflake(id) }
            val who = creator.ifBlank { handle }
            out.add(
                NewsPost(
                    id = id, handle = who, name = displayName, avatar = unproxy(avatar, instance), text = text,
                    time = time, images = images.distinct(), videoUrl = video, videoPoster = poster,
                    url = "https://x.com/$who/status/$id"
                )
            )
        }
        return out
    }

    // ---------------------------------------------------------------- Nitter page

    internal fun parseNitterHtml(html: String, handle: String, instance: String): List<NewsPost> {
        val out = ArrayList<NewsPost>()
        val blocks = html.split("class=\"timeline-item").drop(1)
        for (raw in blocks) {
            val block = raw.substringBefore("<div class=\"quote")
            val link = Regex("class=\"tweet-link\" href=\"/([^/\"]+)/status/(\\d+)").find(raw) ?: continue
            val user = link.groupValues[1]
            val id = link.groupValues[2]
            val name = Regex("class=\"fullname\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL).find(raw)
                ?.groupValues?.get(1)?.replace(Regex("<[^>]+>"), "")?.let { unescape(it).trim() }.orEmpty().ifBlank { user }
            val avatar = Regex("class=\"tweet-avatar\".*?<img[^>]*src=\"([^\"]+)\"", RegexOption.DOT_MATCHES_ALL)
                .find(raw)?.groupValues?.get(1)?.let { unproxy(it, instance) }.orEmpty()
            val content = Regex("class=\"tweet-content media-body\"[^>]*>(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
                .find(block)?.groupValues?.get(1).orEmpty()
            val text = unescape(
                content.replace(Regex("<br\\s*/?>"), "\n").replace(Regex("<[^>]+>"), "")
            ).trim()
            val images = Regex("class=\"still-image\" href=\"([^\"]+)\"").findAll(block)
                .map { unproxy(it.groupValues[1], instance) }.filter { it.isNotBlank() }.distinct().toList()
            var video: String? = null
            var poster: String? = null
            val vm = Regex("<video[^>]*>(.*?)</video>", RegexOption.DOT_MATCHES_ALL).find(block)
            if (vm != null) {
                val tagText = vm.value
                poster = Regex("poster=\"([^\"]+)\"").find(tagText)?.groupValues?.get(1)?.let { unproxy(it, instance) }
                val srcs = Regex("(?:data-url|src)=\"([^\"]+)\"").findAll(tagText).map { unproxy(it.groupValues[1], instance) }.toList()
                video = srcs.firstOrNull { it.contains(".mp4") } ?: srcs.firstOrNull()
            }
            out.add(
                NewsPost(
                    id = id, handle = user, name = name, avatar = avatar, text = text, time = snowflake(id),
                    images = images.filter { it != poster }, videoUrl = video, videoPoster = poster,
                    url = "https://x.com/$user/status/$id"
                )
            )
        }
        return out
    }

    /** Mirrors wrap X's pictures and videos in their own address; this finds the original again. */
    internal fun unproxy(u0: String, instance: String): String {
        val u = unescape(u0)
        val tail = when {
            u.contains("/video/") -> u.substringAfter("/video/").substringAfter('/')
            u.contains("/pic/") -> u.substringAfter("/pic/").removePrefix("orig/").removePrefix("enc/")
            else -> return absolute(u, instance)
        }
        val dec = try { java.net.URLDecoder.decode(tail, "UTF-8") } catch (e: Exception) { return absolute(u, instance) }
        return when {
            dec.startsWith("http") -> dec
            dec.startsWith("media/") || dec.startsWith("tweet_video_thumb/") || dec.startsWith("ext_tw_video_thumb/") ||
                dec.startsWith("amplify_video_thumb/") -> "https://pbs.twimg.com/" + dec + (if (dec.contains('?')) "" else "?name=large")
            dec.contains(".twimg.com") -> "https://" + dec
            else -> absolute(u, instance)
        }
    }

    private fun absolute(u: String, instance: String): String {
        val s = unescape(u)
        return when {
            s.isBlank() -> ""
            s.startsWith("http") -> s
            s.startsWith("//") -> "https:$s"
            s.startsWith("/") -> instance.trimEnd('/') + s
            else -> s
        }
    }

    private fun tag(xml: String, name: String): String? {
        val m = Regex("<" + Regex.escape(name) + "[^>]*>(.*?)</" + Regex.escape(name) + ">", RegexOption.DOT_MATCHES_ALL).find(xml)
            ?: return null
        val raw = m.groupValues[1].trim()
        return if (raw.startsWith("<![CDATA[")) raw.removePrefix("<![CDATA[").removeSuffix("]]>") else unescape(raw)
    }

    internal fun unescape(s: String): String = s
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&apos;", "'").replace("&nbsp;", " ")
        .replace("&amp;", "&")
}
