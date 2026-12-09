package com.tosho.gofilebot

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** What MyAnimeList (through the free Jikan API) knows about a show. */
data class MalInfo(
    val title: String,
    val imageUrl: String,
    val synopsis: String,
    val score: Double?,
    val episodes: Int?,
    val status: String,
    val url: String
)

object MalClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    private val cache = HashMap<String, MalInfo?>()

    /** Best match for a show name, or null when none is found or the lookup fails. */
    suspend fun lookup(show: String): MalInfo? {
        val name = show.trim()
        if (name.isEmpty()) return null
        synchronized(cache) { if (cache.containsKey(name)) return cache[name] }
        val result = withContext(Dispatchers.IO) {
            try {
                val url = "https://api.jikan.moe/v4/anime?limit=1&q=" + URLEncoder.encode(name, "UTF-8")
                val req = Request.Builder().url(url).header("User-Agent", "ToshoDrops/1.0").build()
                client.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) return@withContext null
                    val body = r.body?.string() ?: return@withContext null
                    parse(body)
                }
            } catch (e: Exception) {
                null
            }
        }
        // Only a real answer is remembered; a failed lookup can be tried again.
        if (result != null) synchronized(cache) { cache[name] = result }
        return result
    }

    internal fun parse(body: String): MalInfo? {
        val first = JSONObject(body).optJSONArray("data")?.optJSONObject(0) ?: return null
        val jpg = first.optJSONObject("images")?.optJSONObject("jpg")
        return MalInfo(
            title = first.optString("title_english").ifBlank { first.optString("title") },
            imageUrl = jpg?.optString("large_image_url").orEmpty().ifBlank { jpg?.optString("image_url").orEmpty() },
            synopsis = first.optString("synopsis").takeIf { it != "null" }.orEmpty(),
            score = if (first.isNull("score")) null else first.optDouble("score"),
            episodes = if (first.isNull("episodes")) null else first.optInt("episodes"),
            status = first.optString("status").takeIf { it != "null" }.orEmpty(),
            url = first.optString("url")
        )
    }
}
