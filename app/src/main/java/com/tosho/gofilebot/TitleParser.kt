package com.tosho.gofilebot

import androidx.compose.runtime.Immutable
import java.net.URLEncoder

enum class TagKind { UPLOADER, RESOLUTION, CODEC, DUAL }

@Immutable
data class TitleTag(val text: String, val kind: TagKind)

@Immutable
data class TitleInfo(
    val tags: List<TitleTag>,
    val showName: String,
    val mdlUrl: String,
    val malUrl: String
) {
    /** e.g. "#SubsNoJutsu 1080p #x265" */
    val tagLine: String get() = tags.joinToString(" ") { it.text }
}

/** Reads a release title like "[Group] Show - S02E10 (1080p WEB x265 AAC) [ABC123]". */
object TitleParser {
    private val RES = Regex("""(?i)\b(\d{3,4})p\b""")
    private val FOUR_K = Regex("""(?i)\b4k\b""")
    private val DUAL = Regex("""(?i)dual[\s._-]*audio|\bdual\b""")
    private val CODECS = listOf(
        Regex("""(?i)\bx\.?265\b""") to "#x265",
        Regex("""(?i)\bx\.?264\b""") to "#x264",
        Regex("""(?i)\bh\.?265\b""") to "#H265",
        Regex("""(?i)\bh\.?264\b""") to "#H264",
        Regex("""(?i)\bHEVC\b""") to "#HEVC",
        Regex("""(?i)\bAVC\b""") to "#AVC",
        Regex("""(?i)\bAV1\b""") to "#AV1"
    )

    private val BRACKETS = Regex("""\[[^\]]*\]""")
    private val PARENS = Regex("""\([^)]*\)""")
    private val SPACES = Regex("""\s+""")
    private val CUT = Regex(
        """(?i)(\s-\s*\d{1,4}(v\d)?\b|\bS\d{1,2}\s*E\d{1,4}\b|\bS\d{1,2}\b|\bSeason\s*\d+|\b(EP?|Episode)\s*\d{1,4}\b|\b\d{3,4}p\b|\b(WEB|BD|BluRay|HDTV|DVD)\b|\bx\.?26[45]\b|\bHEVC\b|\bBatch\b|\bComplete\b)"""
    )

    private val LEADING_GROUP = Regex("""^\[([^\]]+)\]""")
    private val TRAILING_NOTE = Regex("""\s*(\([^()]*\)|\[[^\]]*\])\s*$""")
    private val GROUP_TOKEN = Regex("""^[A-Za-z0-9._]*(?:\d|hevc|avc|rip|ray|dl|flac|opus|aac|ddp?|av1)[A-Za-z0-9._]*-([A-Za-z0-9][A-Za-z0-9_.]*(?:-[A-Za-z0-9_]+)?)$""", RegexOption.IGNORE_CASE)

    /**
     * The release group named in a title: "[Group] ..." at the start, or "...H.264-GROUP" at the
     * end (optionally followed by a "(notes)" or "[hash]"). Null when the title names none.
     */
    fun groupOf(title: String): String? {
        val t = title.trim()
        LEADING_GROUP.find(t)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        var rest = t
        var guard = 0
        while (guard++ < 4) {
            val m = TRAILING_NOTE.find(rest) ?: break
            rest = rest.substring(0, m.range.first).trimEnd()
        }
        val last = rest.substringAfterLast(' ')
        val g = GROUP_TOKEN.matchEntire(last)?.groupValues?.get(1) ?: return null
        if (g.all { it.isDigit() } || g.length > 30) return null
        return g
    }

    fun parse(title: String, uploader: String): TitleInfo {
        val tags = ArrayList<TitleTag>()

        val up = uploader.filter { it.isLetterOrDigit() || it == '_' }
        if (up.isNotEmpty()) tags.add(TitleTag("#" + up, TagKind.UPLOADER))

        val res = RES.find(title)
        if (res != null) {
            tags.add(TitleTag("#" + res.groupValues[1] + "p", TagKind.RESOLUTION))
        } else if (FOUR_K.containsMatchIn(title)) {
            tags.add(TitleTag("#4K", TagKind.RESOLUTION))
        }

        for ((regex, tag) in CODECS) {
            if (regex.containsMatchIn(title)) tags.add(TitleTag(tag, TagKind.CODEC))
        }

        if (DUAL.containsMatchIn(title)) tags.add(TitleTag("#DualAudio", TagKind.DUAL))

        val name = showName(title)
        return TitleInfo(tags, name, mdlSearch(name), malSearch(name))
    }

    private val EP_SXE = Regex("""(?i)\bS(\d{1,2})\s*E(\d{1,4})\b""")
    private val EP_DASH = Regex("""(?i)\s-\s*(\d{1,4})(?:v\d)?\b""")

    /** Identifies one episode of one show, e.g. "blackclover|s02e10". Null when the title has no episode. */
    fun episodeKey(title: String): String? {
        val show = showName(title).filter { it.isLetterOrDigit() }.lowercase()
        if (show.isEmpty()) return null
        EP_SXE.find(title)?.let { return show + "|s" + it.groupValues[1].toInt() + "e" + it.groupValues[2].toInt() }
        EP_DASH.find(title)?.let { return show + "|e" + it.groupValues[1].toInt() }
        return null
    }

    /** "Black Clover" out of "[SubsNoJutsu] Black Clover - S02E10 (1080p ...) [975E7ADC]". */
    fun showName(title: String): String {
        var t = title.replace(BRACKETS, " ").replace(PARENS, " ").replace('_', ' ')
        if (!t.trim().contains(' ') && t.count { it == '.' } >= 2) t = t.replace('.', ' ')

        val m = CUT.find(t)
        if (m != null && m.range.first > 0) t = t.substring(0, m.range.first)

        t = t.replace(SPACES, " ").trim(' ', '-', '.', '_', '~')
        if (t.isBlank()) t = title.replace(BRACKETS, " ").replace(SPACES, " ").trim()
        return t
    }

    /**
     * Same link the "Nyaa MyAnimeList Search Button" userscript builds:
     * https://myanimelist.net/anime.php?q=<cleaned title>  (spaces as %20).
     * Our showName() already strips [group], (tech info), episode and quality words.
     */
    fun malSearch(name: String): String =
        "https://myanimelist.net/anime.php?q=" + URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    /** 1503238553 -> "1.40 GB". Empty string when the size is unknown. */
    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        val b = bytes.toDouble()
        return when {
            b >= gb -> String.format(java.util.Locale.US, "%.2f GB", b / gb)
            b >= mb -> String.format(java.util.Locale.US, "%.1f MB", b / mb)
            else -> String.format(java.util.Locale.US, "%.0f KB", b / kb)
        }
    }

    /** Words typed in the search box: "#x265 1080p" -> ["x265","1080p"] (lower case, no '#'). */
    fun searchTokens(query: String): List<String> =
        query.split(' ', ',').map { it.trim().trimStart('#').lowercase() }.filter { it.isNotEmpty() }

    fun mdlSearch(name: String): String =
        "https://mydramalist.com/search?q=" + URLEncoder.encode(name, "UTF-8")

    fun nyaaSearch(title: String): String =
        "https://nyaa.si/?f=0&c=0_0&q=" + URLEncoder.encode(title, "UTF-8")
}
