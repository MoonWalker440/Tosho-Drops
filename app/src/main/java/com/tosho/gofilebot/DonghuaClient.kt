package com.tosho.gofilebot

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A playable + downloadable direct video link. */
data class DonghuaStream(val url: String, val fileName: String, val quality: String)

/** Talks to animexin.dev (episode list, player box) and to Odysee (direct video link). */
class DonghuaClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val ua = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    /**
     * One page of the newest episodes (page 1 = newest). Returns an empty list at the end of the
     * site and null when the site could not be reached.
     */
    fun fetchEpisodes(page: Int): List<DonghuaEpisode>? {
        var reached = false

        // 1) WordPress API (clean JSON)
        try {
            val url = DonghuaParser.SITE + "/wp-json/wp/v2/posts?per_page=24&page=" + page + "&_fields=link,title"
            client.newCall(get(url)).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code == 400 && body.contains("rest_post_invalid_page_number")) return emptyList()
                if (resp.isSuccessful && body.trimStart().startsWith("[")) {
                    reached = true
                    val arr = JSONArray(body)
                    val out = ArrayList<DonghuaEpisode>()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val link = o.optString("link", "")
                        val slug = link.trimEnd('/').substringAfterLast('/')
                        if (!slug.contains("episode", ignoreCase = true)) continue
                        val raw = o.optJSONObject("title")?.optString("rendered", "").orEmpty()
                        val title = DonghuaParser.cleanTitle(raw.ifBlank { DonghuaParser.titleFromSlug(slug) })
                        out.add(DonghuaEpisode(slug, title, link.trimEnd('/') + "/"))
                    }
                    if (out.isNotEmpty()) return out
                }
            }
        } catch (e: Exception) {
            // fall back to reading the web page
        }

        // 2) The normal web pages
        try {
            val url = if (page <= 1) DonghuaParser.SITE + "/" else DonghuaParser.SITE + "/page/" + page + "/"
            client.newCall(get(url)).execute().use { resp ->
                if (resp.code == 404) return emptyList()
                if (resp.isSuccessful) {
                    reached = true
                    return DonghuaParser.parseEpisodeList(resp.body?.string().orEmpty())
                }
            }
        } catch (e: Exception) {
            // handled below
        }
        return if (reached) emptyList() else null
    }

    /**
     * Opens the episode page, picks "Hardsub English Odysee" from the player box and turns it
     * into a direct video link. Throws IOException with a readable message.
     */
    fun resolve(ep: DonghuaEpisode): DonghuaStream {
        val html = client.newCall(get(ep.url)).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Episode page error " + resp.code)
            resp.body?.string().orEmpty()
        }
        val embed = DonghuaParser.pickOdyseeEmbed(html)
            ?: throw IOException("No \"Hardsub English Odysee\" player on this episode")
        val lbry = DonghuaParser.lbryUrlFromEmbed(embed)
            ?: throw IOException("Unknown Odysee link")
        val claim = resolveClaim(lbry)

        val url = streamingUrl(claim, DonghuaParser.signatureFromEmbed(embed))

        val quality = DonghuaParser.qualityLabel(claim.height)
        val ext = claim.sourceName.substringAfterLast('.', "").lowercase().takeIf { it in setOf("mp4", "mkv", "webm", "m4v") } ?: "mp4"
        val fileName = ep.title + (if (quality.isNotEmpty()) " " + quality else "") + "." + ext
        return DonghuaStream(url, fileName, quality)
    }

    private fun resolveClaim(lbryUrl: String): OdyseeClaim {
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("method", "resolve")
            .put("params", JSONObject().put("urls", JSONArray().put(lbryUrl)))
            .put("id", 1)
            .toString()
        var last: Exception? = null
        for (host in listOf(
            "https://api.na-backend.odysee.com/api/v1/proxy?m=resolve",
            "https://api.lbry.tv/api/v1/proxy?m=resolve",
            "https://api.odysee.tv/api/v1/proxy?m=resolve"
        )) {
            try {
                val req = Request.Builder().url(host).header("User-Agent", ua)
                    .post(payload.toRequestBody("application/json".toMediaType())).build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) throw IOException("Odysee error " + resp.code)
                    val result = JSONObject(body).optJSONObject("result") ?: throw IOException("Odysee gave no result")
                    val entry = result.optJSONObject(lbryUrl)
                        ?: result.keys().asSequence().firstOrNull()?.let { result.optJSONObject(it) }
                        ?: throw IOException("Odysee video not found")
                    if (entry.has("error")) throw IOException("Odysee video not found")
                    val claimId = entry.optString("claim_id", "")
                    val name = entry.optString("name", "")
                    val value = entry.optJSONObject("value")
                    val source = value?.optJSONObject("source")
                    val sd = source?.optString("sd_hash", "").orEmpty()
                    if (claimId.isBlank() || name.isBlank() || sd.isBlank()) throw IOException("Odysee video has no stream")
                    return OdyseeClaim(
                        name = name,
                        claimId = claimId,
                        sdHash = sd,
                        sourceName = source?.optString("name", "").orEmpty(),
                        height = value?.optJSONObject("video")?.optInt("height", 0) ?: 0
                    )
                }
            } catch (e: Exception) {
                last = e
            }
        }
        throw IOException(last?.localizedMessage ?: "Could not reach Odysee")
    }

    /**
     * Asks Odysee for the video's stream link, the same call its own player makes. Unlisted
     * videos need [signature]; without it Odysee answers "missing required signature param".
     * Throws IOException with Odysee's own message when it refuses.
     */
    private fun streamingUrl(claim: OdyseeClaim, signature: OdyseeSignature?): String {
        val params = JSONObject()
            .put("uri", "lbry://" + claim.name + "#" + claim.claimId)
            .put("save_file", false)
        if (signature != null) {
            params.put("signature", signature.signature).put("signature_ts", signature.ts)
        }
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("method", "get")
            .put("params", params)
            .put("id", 1)
            .toString()
        val req = Request.Builder().url("https://api.na-backend.odysee.com/api/v1/proxy?m=get")
            .header("User-Agent", ua)
            .post(payload.toRequestBody("application/json".toMediaType())).build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("Odysee error " + resp.code)
            val json = JSONObject(body)
            val result = json.optJSONObject("result") ?: throw IOException("Odysee gave no stream link")
            result.optJSONObject("error")?.let { throw IOException("Odysee: " + it.optString("message", "refused")) }
            val url = result.optString("streaming_url", "")
            if (url.isBlank()) throw IOException("Odysee gave no stream link")
            return url
        }
    }

    private fun get(url: String): Request = Request.Builder()
        .url(url)
        .header("User-Agent", ua)
        .header("Accept", "text/html,application/json")
        .build()
}
