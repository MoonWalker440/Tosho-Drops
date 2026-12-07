package com.tosho.gofilebot

import java.net.URLDecoder
import java.util.Base64

/** One episode listed on animexin.dev. */
data class DonghuaEpisode(val id: String, val title: String, val url: String)

/** The Odysee stream chosen from the "Select video player" box. */
data class OdyseeClaim(
    val name: String,
    val claimId: String,
    val sdHash: String,
    val sourceName: String,
    val height: Int
)

/** Odysee's access signature for an unlisted video. */
data class OdyseeSignature(val signature: String, val ts: String)

/**
 * Pure Kotlin helpers for the Donghua section (no Android classes, so they can be tested anywhere):
 * reading episode lists, finding the "Hardsub English Odysee" player and turning an Odysee
 * embed link into a direct video link.
 */
object DonghuaParser {
    const val SITE = "https://animexin.dev"

    private val ANCHOR = Regex("""<a\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val HREF = Regex("""\bhref\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val TITLE_ATTR = Regex("""\btitle\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
    private val EPISODE_URL = Regex("""^https?://(?:www\.)?animexin\.dev/([^/?#]+)/?$""", RegexOption.IGNORE_CASE)
    private val SUB_SUFFIX = Regex(
        """(?i)[\s,–-]*(?:subtitle\s+)?indonesia[,\s]*(?:and\s+)?english(?:\s+sub(?:title)?)?\s*$"""
    )
    private val OPTION = Regex(
        """<option\b[^>]*\bvalue\s*=\s*["']([^"']*)["'][^>]*>(.*?)</option>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val TAGS = Regex("""<[^>]+>""")
    private val SRC = Regex("""(?i)\bsrc\s*=\s*["']([^"']+)["']""")
    private val ANY_URL = Regex("""https?://[^\s"'<>\\]+""")
    private val ODYSEE_EMBED = Regex("""https?://(?:www\.)?odysee\.com/(?:\$|%24)/embed/[^\s"'<>\\]+""", RegexOption.IGNORE_CASE)
    private val ODYSEE_LABEL = Regex("""(?i)od[yi]s+e+y""")

    /** Episode links found in a page of HTML (home page or /page/N/). Newest first, no repeats. */
    fun parseEpisodeList(html: String): List<DonghuaEpisode> {
        val out = LinkedHashMap<String, DonghuaEpisode>()
        for (m in ANCHOR.findAll(html)) {
            val tag = m.value
            val href = HREF.find(tag)?.groupValues?.get(1)?.let { decode(it) } ?: continue
            val slug = EPISODE_URL.find(href)?.groupValues?.get(1) ?: continue
            if (!slug.contains("episode", ignoreCase = true)) continue
            val url = href.trimEnd('/') + "/"
            if (out.containsKey(slug)) continue
            val rawTitle = TITLE_ATTR.find(tag)?.groupValues?.get(1)?.let { decode(it) }.orEmpty()
            val title = cleanTitle(rawTitle.ifBlank { titleFromSlug(slug) })
            out[slug] = DonghuaEpisode(slug, title, url)
        }
        return out.values.toList()
    }

    /** "Gu An Episode 21 Indonesia, English Sub" -> "Gu An Episode 21". */
    fun cleanTitle(raw: String): String {
        var t = decode(raw).replace(TAGS, " ").replace(Regex("""\s+"""), " ").trim()
        t = SUB_SUFFIX.replace(t, "").trim().trimEnd(',', '-', '–').trim()
        return t.ifBlank { raw.trim() }
    }

    /** "gu-an-episode-21-indonesia-english-sub" -> "Gu An Episode 21 Indonesia English Sub". */
    fun titleFromSlug(slug: String): String =
        slug.split('-').filter { it.isNotEmpty() }
            .joinToString(" ") { w -> w.replaceFirstChar { c -> c.uppercase() } }
            .let { SUB_SUFFIX.replace(it, "").trim() }

    /** One option of the player drop-down: its label and the decoded embed link (if any). */
    data class PlayerOption(val label: String, val embed: String?)

    fun parsePlayerOptions(html: String): List<PlayerOption> =
        OPTION.findAll(html).mapNotNull { m ->
            val label = decode(m.groupValues[2].replace(TAGS, " ")).replace(Regex("""\s+"""), " ").trim()
            if (label.isEmpty()) return@mapNotNull null
            PlayerOption(label, embedFromValue(m.groupValues[1]))
        }.toList()

    /** Option values are either a plain link, an <iframe> or the same thing base64-encoded. */
    fun embedFromValue(valueRaw: String): String? {
        val value = decode(valueRaw).trim()
        if (value.isEmpty()) return null
        if (value.startsWith("http", ignoreCase = true) || value.startsWith("//")) return absolute(value)
        val text = if (value.contains("<") || value.contains("src=")) value else (base64Decode(value) ?: return null)
        val src = SRC.find(text)?.groupValues?.get(1) ?: ANY_URL.find(text)?.value ?: return null
        return absolute(decode(src))
    }

    /**
     * Picks the Odysee embed link for "Hardsub English Odysee". Falls back to the other Odysee
     * player in the box and finally to any Odysee embed link anywhere in the page.
     */
    fun pickOdyseeEmbed(html: String): String? {
        val options = parsePlayerOptions(html)
        fun isOdysee(o: PlayerOption) =
            (o.embed?.contains("odysee.com", ignoreCase = true) == true) || ODYSEE_LABEL.containsMatchIn(o.label)

        val odysee = options.filter { isOdysee(it) && it.embed != null && ODYSEE_EMBED.containsMatchIn(it.embed) }
        odysee.firstOrNull { it.label.contains("english", true) && it.label.contains("hardsub", true) }
            ?.let { return it.embed }
        odysee.firstOrNull { it.label.contains("english", true) }?.let { return it.embed }
        if (odysee.size >= 2) return odysee.last().embed // the English one is listed after the Indonesian one
        if (odysee.size == 1) return odysee.first().embed

        val loose = ODYSEE_EMBED.findAll(html.replace("\\/", "/")).map { decode(it.value) }.distinct().toList()
        if (loose.size >= 2) return loose.last()
        return loose.firstOrNull()
    }

    /**
     * https://odysee.com/$/embed/@chan:7/name:b?r=x  ->  lbry://@chan#7/name#b
     * https://odysee.com/$/embed/name/claimid        ->  lbry://name#claimid
     */
    fun lbryUrlFromEmbed(embed: String): String? {
        val marker = Regex("""(?i)/(?:\$|%24)/embed/""").find(embed) ?: return null
        val path = embed.substring(marker.range.last + 1).substringBefore('?').substringBefore('#').trim('/')
        if (path.isEmpty()) return null
        val segs = path.split('/').filter { it.isNotEmpty() }
            .map { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }
        fun conv(s: String) = s.replaceFirst(':', '#')
        return when {
            segs.size == 1 -> "lbry://" + conv(segs[0])
            segs[0].startsWith("@") -> "lbry://" + conv(segs[0]) + "/" + conv(segs[1])
            else -> "lbry://" + segs[0] + "#" + segs[1].substringBefore(':')
        }
    }

    /**
     * The signature an embed link carries (?signature=..&signature_ts=..). animexin's Odysee
     * videos are unlisted: Odysee only hands out their stream link when this is passed along.
     */
    fun signatureFromEmbed(embed: String): OdyseeSignature? {
        val params = embed.substringAfter('?', "").substringBefore('#').split('&').mapNotNull { p ->
            val i = p.indexOf('=')
            if (i <= 0) null else p.substring(0, i) to URLDecoder.decode(p.substring(i + 1), "UTF-8")
        }.toMap()
        val signature = params["signature"]
        val ts = params["signature_ts"]
        return if (!signature.isNullOrBlank() && !ts.isNullOrBlank()) OdyseeSignature(signature, ts) else null
    }

    fun qualityLabel(height: Int): String = if (height > 0) height.toString() + "p" else ""

    private fun absolute(u: String): String = if (u.startsWith("//")) "https:" + u else u

    private fun base64Decode(s: String): String? = try {
        val clean = s.trim().replace('-', '+').replace('_', '/').replace(Regex("""\s"""), "")
        String(Base64.getMimeDecoder().decode(clean), Charsets.UTF_8)
    } catch (e: Exception) {
        null
    }

    private fun decode(s: String): String {
        if (!s.contains('&')) return s
        var out = s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#039;", "'").replace("&#39;", "'").replace("&apos;", "'")
        out = Regex("""&#(\d+);""").replace(out) { r ->
            val code = r.groupValues[1].toIntOrNull()
            if (code != null && code in 1..0xFFFF) code.toChar().toString() else r.value
        }
        return out.replace("&amp;", "&")
    }
}
