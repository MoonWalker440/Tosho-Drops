package com.tosho.gofilebot

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class TelegramClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /** Builds the message text. Kept separate so it can be tested without the network. */
    fun buildMessage(release: ToshoRelease): String {
        val info = TitleParser.parse(release.title, release.uploader)
        val sb = StringBuilder()
        sb.append("<b>" + escapeHtml(release.title) + "</b>\n")
        // Uploader as a quote block
        sb.append("<blockquote>Uploader: " + escapeHtml(release.uploader) + "</blockquote>\n")
        // Same hashtags as the app, e.g. "#SubsNoJutsu 1080p #x265"
        if (info.tags.isNotEmpty()) sb.append(escapeHtml(info.tagLine) + "\n")
        val size = TitleParser.formatSize(release.size)
        if (size.isNotEmpty()) sb.append("<b>Size:</b> " + size + "\n")
        sb.append("\n")

        if (release.gofileLinks.size == 1) {
            val singleUrl = release.gofileLinks[0].url
            sb.append("<b>GoFile DDL:</b> <a href=\"" + singleUrl + "\">" + singleUrl + "</a>\n")
        } else {
            sb.append("<b>GoFile DDLs (" + release.gofileLinks.size + " files):</b>\n")
            release.gofileLinks.take(15).forEach { item ->
                sb.append("• <a href=\"" + item.url + "\">" + escapeHtml(item.fileName) + "</a>\n")
            }
            if (release.gofileLinks.size > 15) {
                val rem = release.gofileLinks.size - 15
                sb.append("<i>...and " + rem + " more files on post</i>\n")
            }
        }
        return sb.toString().trimEnd()
    }

    /** Posts one release. Buttons: AnimeTosho + Nyaa, then MyAnimeList + MyDramaList. */
    fun sendRelease(token: String, chatId: String, release: ToshoRelease): Boolean {
        val info = TitleParser.parse(release.title, release.uploader)
        val nyaa = release.nyaaUrl ?: TitleParser.nyaaSearch(release.title)

        fun btn(text: String, url: String) = JSONObject().put("text", text).put("url", url)

        val rows = JSONArray()
            .put(JSONArray().put(btn("AnimeTosho", release.postUrl)).put(btn("Nyaa", nyaa)))
            .put(JSONArray().put(btn("MyAnimeList", info.malUrl)).put(btn("MyDramaList", info.mdlUrl)))

        val payload = JSONObject()
            .put("chat_id", chatId)
            .put("text", buildMessage(release))
            .put("parse_mode", "HTML")
            .put("disable_web_page_preview", true)
            .put("reply_markup", JSONObject().put("inline_keyboard", rows))

        val req = Request.Builder()
            .url("https://api.telegram.org/bot" + token + "/sendMessage")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(req).execute().use { return it.isSuccessful }
    }

    private fun escapeHtml(input: String): String {
        return input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
    }
}
